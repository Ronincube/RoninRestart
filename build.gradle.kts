plugins {
    java
}

group = "net.ronincube"
version = "1.0.0"

java {
    // bytecode stays Java 21, but newer velocity-api jars declare a higher JVM: do not let Gradle reject them
    disableAutoTargetJvm()
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
    // LimboAPI is not on a reliable public Maven repo: drop the LimboAPI plugin jar into libs/
    // (https://github.com/Elytrium/LimboAPI/releases). It is only needed to compile.
    compileOnly(fileTree("libs") { include("*.jar") })
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    // velocity-plugin.json is written by hand (src/main/resources), skip Velocity's annotation processor
    options.compilerArgs.add("-proc:none")
}

tasks.processResources {
    filesMatching("velocity-plugin.json") {
        expand("version" to project.version)
    }
}

tasks.jar {
    archiveFileName.set("RoninRestart-${project.version}.jar")
}
