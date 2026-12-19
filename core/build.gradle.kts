import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Android-free on purpose: the privacy, cost and eval logic runs on any machine.
plugins { id("org.jetbrains.kotlin.jvm") }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    // Android ships org.json, so the app does not need this copy.
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

tasks.test { inputs.file(rootDir.resolve("evals/cases.jsonl")) }

tasks.register<JavaExec>("demoPhrases") {
    group = "verification"
    description = "Exercise the same demo phrases offline and online, without live cloud calls."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.bynapse.core.DemoPhrasesKt")
    workingDir = rootDir
    jvmArgs("-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8")
}

tasks.register<JavaExec>("eval") {
    group = "verification"
    description = "Runs a .jsonl case file. New data: ./gradlew :core:eval -Pcases=path/to/file.jsonl"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.bynapse.core.EvalMainKt")
    workingDir = rootDir
    jvmArgs("-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8")
    args((findProperty("cases") as String?) ?: "evals/cases.jsonl")
}

tasks.register<JavaExec>("review") {
    group = "verification"
    description = "Run the JVM tests and supplied cases, then audit the saved phone traces without calling providers."
    dependsOn("test", "eval")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.bynapse.core.PhoneEvidenceKt")
    workingDir = rootDir
    jvmArgs("-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8")
}
