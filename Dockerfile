FROM debian:trixie-slim AS builder
WORKDIR /retro-game-src
# Install packages needed to build the game.
RUN \
  apt-get update && \
  apt-get install -y --no-install-recommends \
    build-essential \
    cmake \
    maven \
    openjdk-21-jdk && \
  rm -rf /var/lib/apt/lists/*
# Build the battle engine.
COPY battle-engine battle-engine
RUN \
  JAVA_HOME="$(dirname $(dirname $(readlink -f $(which java))))" cmake -B build -DCMAKE_BUILD_TYPE=Release battle-engine && \
  cmake --build build
# Build the game.
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -DskipTests package

FROM debian:trixie-slim
WORKDIR /retro-game
# Install packages needed to run the game.
RUN \
  apt-get update && \
  apt-get install -y --no-install-recommends openjdk-21-jre-headless && \
  rm -rf /var/lib/apt/lists/* && \
  # Create a user to run the game.
  useradd --system --no-create-home --shell /usr/sbin/nologin retro-game
COPY --from=builder /retro-game-src/build/libBattleEngine.so .
COPY --from=builder /retro-game-src/target/retro-game-*.jar retro-game.jar
USER retro-game
CMD ["java", "-Djava.library.path=.", "-jar", "retro-game.jar"]
