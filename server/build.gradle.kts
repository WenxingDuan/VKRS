plugins {
    java
    id("org.springframework.boot")
}

group = "com.vkrs"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:3.5.15"))

    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.flywaydb:flyway-core:12.8.1")
    implementation("org.xerial:sqlite-jdbc:3.53.2.0")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

val frontendDir = rootProject.layout.projectDirectory.dir("frontend")
val frontendDistDir = frontendDir.dir("dist")
val npmCommand = if (System.getProperty("os.name").lowercase().contains("windows")) {
    "npm.cmd"
} else {
    "npm"
}

val frontendInstall = tasks.register<Exec>("frontendInstall") {
    workingDir = frontendDir.asFile
    commandLine(npmCommand, "ci")

    inputs.files(
        frontendDir.file("package.json"),
        frontendDir.file("package-lock.json")
    )
    outputs.file(frontendDir.file("node_modules/.package-lock.json"))
}

val frontendBuild = tasks.register<Exec>("frontendBuild") {
    dependsOn(frontendInstall)
    workingDir = frontendDir.asFile
    commandLine(npmCommand, "run", "build")

    inputs.files(
        frontendDir.file("index.html"),
        frontendDir.file("package.json"),
        frontendDir.file("package-lock.json"),
        frontendDir.file("tsconfig.json"),
        frontendDir.file("tsconfig.app.json"),
        frontendDir.file("tsconfig.node.json"),
        frontendDir.file("vite.config.ts")
    )
    inputs.dir(frontendDir.dir("src"))
    outputs.dir(frontendDistDir)
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    dependsOn(frontendBuild)
    doFirst {
        delete(layout.buildDirectory.dir("resources/main/static"))
    }
    from(frontendDistDir) {
        into("BOOT-INF/classes/static")
    }
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    workingDir = rootProject.projectDir
}
