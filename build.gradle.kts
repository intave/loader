import xyz.jpenilla.runpaper.task.RunServer

plugins {
    id("java")
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

group = "de.jpx3"
version = "1.0.4"

repositories {
    mavenCentral()
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/")
    maven("https://repo.md-5.net/content/repositories/snapshots/")
    maven("https://oss.sonatype.org/content/repositories/snapshots/")
}

dependencies {
    val spigot = "org.spigotmc:spigot-api:1.12.2-R0.1-SNAPSHOT"
    val gson = "com.google.code.gson:gson:2.8.9"
    compileOnly(spigot) {
        isTransitive = false
    }
    compileOnly(gson)

    testImplementation(spigot) {
        exclude(group = "net.md-5")
    }
    testImplementation(gson)
    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(8)
}

tasks.processResources {
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.jar {
    archiveFileName.set("IntaveLoader.jar")
}

tasks.runServer {
    minecraftVersion("26.1.2")
    jvmArgs("-Dcom.mojang.eula.agree=true")
}

tasks.register<RunServer>("runPaper26_3") {
    group = "run paper"
    description = "Run Paper 26.3 with IntaveLoader"
    minecraftVersion("26.3")
    runDirectory.set(layout.projectDirectory.dir("runs/paper_26.3-j25"))
    pluginJars.from(tasks.jar)
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(25))
    })
    jvmArgs("-Dcom.mojang.eula.agree=true")
    args("-o", "false")
}

tasks.test {
    useJUnitPlatform()
}
