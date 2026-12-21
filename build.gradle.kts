import dev.detekt.gradle.Detekt
import org.jmailen.gradle.kotlinter.tasks.FormatTask
import org.jmailen.gradle.kotlinter.tasks.LintTask

plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.kapt)
  alias(libs.plugins.kotlin.allopen)
  alias(libs.plugins.micronaut.application)
  alias(libs.plugins.micronaut.openapi)
  alias(libs.plugins.shadow)
  alias(libs.plugins.kotlinter)
  alias(libs.plugins.detekt)
}

group = "com.leeturner.mtui"

repositories {
  mavenCentral()
}

dependencies {
    kapt(libs.picocli.codegen)
    kapt(libs.micronaut.serde.processor)

    implementation(libs.picocli)
    implementation(libs.micronaut.kotlin.extension.functions)
    implementation(libs.micronaut.kotlin.runtime)
    implementation(libs.micronaut.picocli)
    implementation(libs.micronaut.serde.jackson)
    implementation(libs.micronaut.http.client)

    implementation(platform(libs.tamboui.bom))
    // For Toolkit DSL (recommended)
    implementation(libs.tamboui.toolkit)
    // JLine backend (required)
    implementation(libs.tamboui.jline3.backend)

    implementation(libs.kotlin.reflect)
    implementation(libs.arrow.core)

    runtimeOnly(libs.logback.classic)

    testImplementation(libs.junit.platform.suite)
    testImplementation(libs.strikt.core)
    testImplementation(libs.strikt.arrow)
    testImplementation(libs.wiremock.micronaut)
    testImplementation(libs.archunit.junit5)

    detektPlugins(libs.arrow.detekt.rules)

    // The OpenAPI generator is the only thing still on Jackson 2 and Guava; keep them past the open advisories
    "openApiGeneratorClasspath"(platform(libs.jackson2.bom))
    "openApiGeneratorClasspath"(platform(libs.guava.bom))

    // detekt and ktlint bundle the Kotlin analysis API, which pulls in old Guava and OpenTelemetry; keep them past the open advisories.
    // Constraints, not platforms: any dependency on "detekt" replaces the detekt-cli it adds by default
    constraints {
        for (tool in listOf("detekt", "ktlint")) {
            add(tool, libs.guava)
            add(tool, libs.opentelemetry.api)
        }
    }
}

// The analysis API also pulls in org.lz4:lz4-java, which is abandoned with open advisories; its fixes ship in the at.yawk.lz4 fork
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("org.lz4:lz4-java")).using(module(libs.lz4.java.get().toString()))
    }
}


application {
    mainClass = "com.leeturner.mtui.MtuiCommand"
}
java {
    sourceCompatibility = JavaVersion.toVersion("25")
}

kotlin {
    jvmToolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

detekt {
  toolVersion = libs.versions.detekt.get()
  config.setFrom(file("config/detekt/detekt.yml"))
  buildUponDefaultConfig = true
}

// The arrow rules need type resolution, which only detektMain and detektTest have
tasks.check { dependsOn(tasks.detektMain, tasks.detektTest) }

micronaut {
  version(libs.versions.micronaut.version.get())
    testRuntime("junit5")
    processing {
        incremental(true)
        annotations("com.leeturner.mtui.*")
    }
  openapi {
    // The plugin defaults to an older generator (7.0.0)
    version.set(libs.versions.micronaut.openapi.generator.get())
    client(file("src/main/openapi/micronaut-launch-5.2.2.yml")) {
      apiPackageName.set("com.leeturner.mtui.adapters.outbound.http.client.api")
      apiNamePrefix.set("MicronautLaunch")

      modelPackageName.set("com.leeturner.mtui.adapters.outbound.http.client.model")
      modelNamePrefix.set("MicronautLaunch")

      clientId.set("micronaut-launch")

      // Supports Kotlin codegen too
      lang.set("kotlin")
      useSealed.set(true)
      useReactive.set(false)
      useOptional.set(true)

      // The generator inlines `items: allOf: [$ref]` as duplicate *AllOfOptions models, point them back at the real ones
      val modelPackage = modelPackageName.get()
      schemaMapping.set(
        listOf("ApplicationType", "JdkVersion", "Language", "TestFramework", "BuildTool").associate {
          "${it}SelectOptions_allOf_options" to "$modelPackage.MicronautLaunch${it}Info"
        },
      )
    }
  }
}

// JLine loads its native library, which Java 25 warns about on every run unless the jar allows it
tasks.shadowJar {
  manifest {
    attributes("Enable-Native-Access" to "ALL-UNNAMED")
  }
}

graalvmNative {
  binaries {
    named("main") {
      // The binary is mtui, not the project name
      imageName = "mtui"
      // The native-image counterpart of the shadow jar's Enable-Native-Access, for JLine
      buildArgs.add("--enable-native-access=ALL-UNNAMED")
    }
  }
}

// mtui --version reads the project version from application.properties
tasks.processResources {
  // Read at configuration time: the configuration cache forbids reaching for project while the task runs
  val version = project.version.toString()
  inputs.property("version", version)
  filesMatching("application.properties") { filter { it.replace("@version@", version) } }
}

tasks.named<io.micronaut.gradle.docker.MicronautDockerfile>("dockerfile") {
  baseImage = "eclipse-temurin:25-jre"
}

tasks.named<io.micronaut.gradle.docker.NativeImageDockerfile>("dockerfileNative") {
    jdkVersion = "25"
}

tasks.withType<LintTask> {
  exclude { it.file.path.contains("build/generated/openapi") }
}

tasks.withType<FormatTask> {
  exclude { it.file.path.contains("build/generated/openapi") }
}

tasks.withType<Detekt> {
  exclude { it.file.path.contains("build/generated/openapi") }
}
