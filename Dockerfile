#
# Runtime image for kbadmapp. The Maven build is expected to have run
# beforehand (see build.sh): kbadmlib installed to the local repository
# and kbadmapp packaged. spring-boot-maven-plugin repackages the war
# into an *executable* Spring Boot war (embedded Tomcat inside), so it
# runs directly with java -jar.
#
# The app listens on Spring Boot's default port (8080); override at run
# time with -e SERVER_PORT=... if needed.
#
# https://hub.docker.com/_/eclipse-temurin
#
FROM eclipse-temurin:17-jre-noble

# WAR_FILE is the path to the war within the build context; build.sh
# stages it as dist/kbadmapp.war (target/ is .dockerignored).
ARG WAR_FILE=dist/kbadmapp.war

# Extra JVM flags at run time, e.g. -e JAVA_OPTS="-Xmx512m"
ENV JAVA_OPTS=""

COPY ${WAR_FILE} /app/kbadmapp.war
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -jar /app/kbadmapp.war"]
