plugins { java }

tasks.register<JavaExec>("renderReplay") {
    dependsOn("testClasses")
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.carmaps.ReplayPreview")
    jvmArgs("-Djava.awt.headless=true")
    args(rootProject.file("docs").absolutePath)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

sourceSets.main {
    java.srcDir("../app/src/main/java")
    java.include("com/carmaps/Nav.java", "com/carmaps/Geo.java", "com/carmaps/Guidance.java",
        "com/carmaps/JourneySimulator.java", "com/carmaps/Replay.java", "com/carmaps/RegionBuilder.java")
}

dependencies {
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

tasks.jar {
    archiveFileName.set("JourneySimulator.jar")
    manifest { attributes["Main-Class"] = "com.carmaps.JourneySimulator" }
    from({ configurations.runtimeClasspath.get().map { zipTree(it) } }) {
        include("org/json/**", "META-INF/LICENSE*")
    }
}
