// Protocol code with no Android dependency, so it can be tested on any JVM.
// Android's minSdk is 25: avoid newer JDK APIs such as java.util.Base64 or readNBytes().
plugins { id("org.jetbrains.kotlin.jvm") }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("com.google.zxing:core:3.5.3")
    compileOnly("org.json:json:20240303") // Android ships org.json
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
tasks.test { testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }

// Prints the class path for src/webTest/cast.test.js, which runs WebDemo.
tasks.register("webDemoClasspath") {
    dependsOn(tasks.testClasses)
    val path = sourceSets.test.get().runtimeClasspath
    doLast { println(path.asPath) }
}
