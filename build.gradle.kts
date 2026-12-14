plugins {
    java
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.management)
}

group = "com.diagramio"
version = "0.0.1-SNAPSHOT"
description = "Backend REST API cho dịch vụ vẽ sơ đồ UML/ERD trực tuyến"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
}


dependencies {
    // Resilience
    implementation(libs.resilience4j.circuitbreaker)

    // Spring Boot Starters
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.spring.boot.starter.data.redis)
    implementation(libs.spring.boot.starter.security)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.spring.boot.starter.actuator)

    // Database & Monitoring
    runtimeOnly(libs.flyway.database.postgresql)
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.micrometer.registry.prometheus)

    // OpenAPI
    implementation(libs.springdoc.openapi)

    // Development
    developmentOnly(libs.spring.boot.docker.compose)

    // Caching
    implementation(libs.caffeine)

    // JWT
    implementation(libs.jjwt.api)
    runtimeOnly(libs.jjwt.impl)
    runtimeOnly(libs.jjwt.jackson)

    // Testing
    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.spring.boot.starter.security.test)
    testImplementation(libs.spring.boot.starter.data.jpa.test)
    testImplementation(libs.spring.boot.starter.flyway.test)
    testImplementation(libs.spring.boot.starter.validation.test)
    testImplementation(libs.archunit)

    // Testcontainers
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.testcontainers.postgresql)

    testRuntimeOnly(libs.junit.platform.launcher)
}


tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:deprecation"))
}

tasks.withType<org.springframework.boot.gradle.tasks.run.BootRun> {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    val podmanSock = file("/run/user/1000/podman/podman.sock")
    if (podmanSock.exists() && System.getenv("DOCKER_HOST") == null) {
        environment("DOCKER_HOST", "unix://${podmanSock.absolutePath}")
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    jvmArgs(
        "-Dnet.bytebuddy.experimental=true",
        "--enable-native-access=ALL-UNNAMED"
    )

    // Tự động kết nối Podman socket nếu có trên hệ thống để chạy Testcontainers
    val podmanSock = file("/run/user/1000/podman/podman.sock")
    if (podmanSock.exists() && System.getenv("DOCKER_HOST") == null) {
        environment("DOCKER_HOST", "unix://${podmanSock.absolutePath}")
        environment("TESTCONTAINERS_RYUK_DISABLED", "true")
    }

    // Cho phép bỏ qua test E2E: ./gradlew test -PskipE2e hoặc ./gradlew test -DskipE2e
    if (project.hasProperty("skipE2e") || System.getProperty("skipE2e") != null) {
        filter {
            excludeTestsMatching("com.diagramio.e2e.*")
        }
    }
}
