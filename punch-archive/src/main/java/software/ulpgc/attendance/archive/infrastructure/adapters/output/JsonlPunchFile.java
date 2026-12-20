package software.ulpgc.attendance.archive.infrastructure.adapters.output;

import com.google.gson.JsonParseException;
import software.ulpgc.attendance.archive.application.domain.model.ArchivedPunch;
import software.ulpgc.attendance.archive.infrastructure.json.PunchJson;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

final class JsonlPunchFile {
    static void append(Path file, String json) throws IOException {
        ByteBuffer line = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(json + "\n"));
        Files.createDirectories(file.getParent());
        try (FileChannel channel = FileChannel.open(file, CREATE, WRITE, APPEND)) {
            writeAndForce(channel, line);
        }
    }

    static Contents read(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        List<ArchivedPunch> records = new ArrayList<>();
        int startOfLine = 0;
        for (int end = 0; end < bytes.length; end++) {
            if (bytes[end] == '\n') {
                records.add(decode(file, records.size() + 1, bytes, startOfLine, end));
                startOfLine = end + 1;
            }
        }
        return new Contents(records, new Tail(startOfLine, Arrays.copyOfRange(bytes, startOfLine, bytes.length)));
    }

    private static ArchivedPunch decode(Path file, int line, byte[] bytes, int start, int end) throws IOException {
        try {
            String json = StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(bytes, start, end - start)).toString();
            return PunchJson.decodeStored(json);
        } catch (CharacterCodingException | JsonParseException | IllegalArgumentException
                 | ArithmeticException | DateTimeException e) {
            throw new IOException("Invalid punch in " + file + " at line " + line, e);
        }
    }

    static void preserveAndTruncateTail(Path file, Tail tail) throws IOException {
        Path fragment = Files.createTempFile(file.getParent(), file.getFileName() + "-", ".partial");
        try (FileChannel channel = FileChannel.open(fragment, WRITE)) {
            writeAndForce(channel, ByteBuffer.wrap(tail.bytes()));
        }
        try (FileChannel channel = FileChannel.open(file, WRITE)) {
            channel.truncate(tail.start());
            channel.force(true);
        }
    }

    private static void writeAndForce(FileChannel channel, ByteBuffer bytes) throws IOException {
        while (bytes.hasRemaining())
            channel.write(bytes);
        channel.force(true);
    }

    record Contents(List<ArchivedPunch> records, Tail tail) {
    }

    record Tail(int start, byte[] bytes) {
    }
}
