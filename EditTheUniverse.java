///usr/bin/env -S -u TORNADOVM_HOME jbang "$0" "$@" ; exit $?
//JAVA 25+
//DESCRIPTION Change the law of gravity in Java while galaxies of a million stars run on the GPU, or let a language model do it. Quarkus, TornadoVM, jitLLM
//DEPS io.quarkus:quarkus-bom:4.0.1@pom
//DEPS io.quarkus:quarkus-jackson
//DEPS io.quarkus:quarkus-websockets-next
//DEPS io.github.beehive-lab:tornado-api:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-runtime:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-drivers-cuda:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-drivers-metal:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:jitllm:3.3.0-jdk22plus
//SOURCES src/main/java/demo/universe/Door.java
//SOURCES src/main/java/demo/universe/Eye.java
//SOURCES src/main/java/demo/universe/Galaxy.java
//SOURCES src/main/java/demo/universe/Law.java
//SOURCES src/main/java/demo/universe/HereSocket.java
//SOURCES src/main/java/demo/universe/Leave.java
//SOURCES src/main/java/demo/universe/Main.java
//SOURCES src/main/java/demo/universe/SkySocket.java
//SOURCES src/main/java/demo/universe/Universe.java
//SOURCES src/main/java/demo/universe/Wisher.java
//FILES META-INF/resources/app.js=src/main/resources/META-INF/resources/app.js
//FILES META-INF/resources/index.html=src/main/resources/META-INF/resources/index.html
//FILES META-INF/resources/style.css=src/main/resources/META-INF/resources/style.css
//FILES application.properties=src/main/resources/application.properties
//COMPILE_OPTIONS -parameters
//RUNTIME_OPTIONS --add-modules jdk.incubator.vector --enable-native-access=ALL-UNNAMED -XX:MaxDirectMemorySize=8g --add-opens java.base/java.lang=ALL-UNNAMED
