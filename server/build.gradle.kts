plugins {
    java
    id("org.springframework.boot") version "4.2.0"
}

group = "dev.paraquiz"
version = "2.0.0"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

repositories { mavenCentral() }

val testcontainersVersion = "2.0.5"

dependencies {
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("com.networknt:json-schema-validator:3.0.9")

    testImplementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    testImplementation("org.testcontainers:testcontainers:$testcontainersVersion")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter:$testcontainersVersion")
    testImplementation("com.redis:testcontainers-redis:3.0.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// The JSON Schema contract (generated from packages/shared) is the single source of truth (ADR-0014).
// The built web client (npm run build -w @paraquiz/web), when present, is served from the same jar (NFR-7).
val webDist = rootProject.file("apps/web/dist")
tasks.processResources {
    from(rootProject.file("contract/schemas")) { into("contract") }
    from(webDist) { into("static") }
    inputs.files(webDist).withPropertyName("webDist").optional()
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror", "-parameters"))
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("-XX:+EnableDynamicAgentLoading")
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

tasks.bootJar { archiveFileName = "paraquiz-server.jar" }
