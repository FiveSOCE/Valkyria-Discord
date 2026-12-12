plugins { java }
group = "gg.valkyria"
version = "0.1.0"
repositories { mavenCentral(); maven("https://repo.papermc.io/repository/maven-public/") }
val paperApiVersion = providers.gradleProperty("paperApiVersion").orElse("1.21.11-R0.1-SNAPSHOT")
val compileJavaVersion = providers.gradleProperty("compileJavaVersion").map(String::toInt).orElse(21)
val bytecodeJavaVersion = providers.gradleProperty("bytecodeJavaVersion").map(String::toInt).orElse(21)
dependencies {
    compileOnly("net.dv8tion:JDA:5.3.2")
    compileOnly("io.papermc.paper:paper-api:${paperApiVersion.get()}")
    testImplementation("io.papermc.paper:paper-api:${paperApiVersion.get()}")
    testImplementation("net.dv8tion:JDA:5.3.2")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
java { toolchain.languageVersion.set(JavaLanguageVersion.of(compileJavaVersion.get())) }
tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8"; options.release.set(bytecodeJavaVersion.get()) }
tasks.test { useJUnitPlatform() }
tasks.jar { archiveFileName.set("ValkyriaDiscord_1.21.11-26.3.jar") }
