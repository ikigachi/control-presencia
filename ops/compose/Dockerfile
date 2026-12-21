FROM eclipse-temurin:27-jre
WORKDIR /app
COPY --chown=10001:10001 employee-service/target/employee-service-1.0-SNAPSHOT-app.jar employee-service.jar
COPY --chown=10001:10001 building-service/target/building-service-1.0-SNAPSHOT-app.jar building-service.jar
COPY --chown=10001:10001 employee-admin/target/employee-admin-1.0-SNAPSHOT-app.jar employee-admin.jar
COPY --chown=10001:10001 building-admin/target/building-admin-1.0-SNAPSHOT-app.jar building-admin.jar
COPY --chown=10001:10001 tracking-service/target/tracking-service-1.0-SNAPSHOT-app.jar tracking-service.jar
COPY --chown=10001:10001 storer/target/storer-1.0-SNAPSHOT-app.jar storer.jar
COPY --chown=10001:10001 attendance-service/target/attendance-service-1.0-SNAPSHOT.jar attendance-service.jar
COPY --chown=10001:10001 attendance-web/target/attendance-web-1.0-SNAPSHOT.jar attendance-web.jar
RUN install -d -o 10001 -g 10001 /data /lake
USER 10001:10001
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar"]
