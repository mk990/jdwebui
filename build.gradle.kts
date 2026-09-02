plugins {
    kotlin("jvm") version "1.9.0"
    application
}

group = "dev.jdlocal"
version = "1.0.0"

repositories { mavenCentral() }

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
}

kotlin { jvmToolchain(17) }

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    kotlinOptions.jvmTarget = "1.8"
}

application {
    mainClass.set("dev.jdlocal.demo.DemoMainKt")
    applicationDefaultJvmArgs = listOf("--add-modules=jdk.httpserver")
}

val frontendBuild by tasks.registering(Exec::class) {
    onlyIf { providers.gradleProperty("skipFrontend").orNull != "true" }
    workingDir(projectDir)
    commandLine("bun", "run", "build:web")
    inputs.file("package.json")
    inputs.file("bun.lock")
    inputs.file("vite.config.ts")
    inputs.file("tsconfig.json")
    inputs.dir("frontend")
    outputs.files(
        "src/main/resources/web/index.html",
        "src/main/resources/web/app.css",
        "src/main/resources/web/app.js",
        "src/main/resources/web/favicon.svg",
    )
}

tasks.processResources { dependsOn(frontendBuild) }

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    jvmArgs("--add-modules=jdk.httpserver")
}

tasks.jar {
    archiveBaseName.set("JDLocalWebUI")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(configurations.runtimeClasspath.get().filter { it.name.endsWith(".jar") }.map(::zipTree))
    manifest.attributes["Implementation-Title"] = "JDownloader Local Web UI"
    manifest.attributes["Implementation-Version"] = project.version
    manifest.attributes["Main-Class"] = "dev.jdlocal.demo.DemoMainKt"
    exclude("jd/plugins/**")
    exclude("org/appwork/storage/config/annotations/**")
    exclude("org/appwork/txtresource/**")
    exclude("org/jdownloader/extensions/AbstractExtension.class")
    exclude("org/jdownloader/extensions/ExtensionConfigPanel.class")
    exclude("org/jdownloader/extensions/StartException.class")
    exclude("org/jdownloader/extensions/StopException.class")
}
