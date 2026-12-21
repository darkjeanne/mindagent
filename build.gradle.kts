plugins{
    java
}

sourceSets.main{
    java.setSrcDirs(listOf("src"))
}

// Mindustry version to depend on.
// Valid values:
// - latest: depend on the latest release of mindustry
// - be: depend on the very latest commit of mindustry
// - v<number>: depend on a specific version
val mindustryVersion = "v160"
val isWindows = System.getProperty("os.name").lowercase().contains("windows")
val sdkRoot: String? = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
val projectName = project.name

repositories{
    mavenCentral()

    //Downloads the dependencies JAR file from Mindustry releases; does not use any real repository. Surprisingly, this is the most reliable option.
    ivy{
        url = uri("https://github.com/")
        patternLayout{
            val pattern = when(mindustryVersion){
                "latest" -> "/[organisation]/[module]/releases/[revision]/download/dependencies.jar" //latest stable release
                "be" -> "/[organisation]/[module]/releases/download/master/[revision].jar" //latest commit (BE)
                else -> "/[organisation]/[module]/releases/download/[revision]/dependencies.jar" //specific release
            }
            val path = pattern.substring(0, pattern.lastIndexOf('/'))

            artifact("$path/[classifier].jar")
            artifact(pattern.replaceFirst(Regex("""\.jar$"""), "(-[classifier]).jar"))
        }
        metadataSources{ artifact() }

        content{
            if(mindustryVersion == "be"){
                //BE artifact version is always 'latest'
                includeVersion("Anuken", "MindustryBuilds", "latest")
            }else{
                includeVersion("Anuken", "Mindustry", mindustryVersion)
            }
        }
    }
}

java{
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies{
    compileOnly(if(mindustryVersion == "be") "Anuken:MindustryBuilds:latest" else "Anuken:Mindustry:$mindustryVersion")
}

tasks.jar{
    archiveFileName.set("${projectName}Desktop.jar")

    from(configurations.runtimeClasspath.map{ files ->
        files.map{ if(it.isDirectory) it else zipTree(it) }
    })

    from(projectDir){
        include("mod.hjson")
        include("icon.png")
    }

    from("assets/"){
        include("**")
    }
}

val mindustryModsDir: File? = run{
    val override = (project.findProperty("mindustryModsDir") as String?)?.takeIf{ it.isNotBlank() }
        ?: System.getenv("MINDUSTRY_MODS_DIR")?.takeIf{ it.isNotBlank() }
    if(override != null){
        File(override)
    }else{
        val os = System.getProperty("os.name").lowercase()
        when{
            os.contains("windows") -> System.getenv("APPDATA")?.let{ File(it, "Mindustry/mods") }
            os.contains("mac") -> File(System.getProperty("user.home"), "Library/Application Support/Mindustry/mods")
            else -> {
                val xdg = System.getenv("XDG_DATA_HOME")?.takeIf{ it.isNotBlank() }
                    ?: "${System.getProperty("user.home")}/.local/share"
                File(xdg, "Mindustry/mods")
            }
        }
    }
}

val copyModToMindustry = tasks.register<Copy>("copyModToMindustry"){
    val targetDir = mindustryModsDir
    onlyIf{ !project.hasProperty("skipModCopy") && targetDir != null && targetDir.exists() }
    from(tasks.jar.flatMap{ it.archiveFile })
    if(targetDir != null){
        into(targetDir)
    }
    rename{ "MindAgent.jar" }
    doLast{
        if(targetDir != null){
            println("Copied MindAgent JAR to ${File(targetDir, "MindAgent.jar").absolutePath}")
        }
    }
}

tasks.jar.configure{
    finalizedBy(copyModToMindustry)
}

val jarAndroid = tasks.register("jarAndroid"){
    dependsOn(tasks.jar)

    doLast{
        val sdk = sdkRoot?.let{ File(it) }
        if(sdk == null || !sdk.exists()){
            throw GradleException("No valid Android SDK found. Ensure that ANDROID_HOME is set to your Android SDK directory.")
        }

        val platformRoot = File(sdk, "platforms").listFiles()
            ?.sortedDescending()
            ?.firstOrNull{ File(it, "android.jar").exists() }
            ?: throw GradleException("No android.jar found. Ensure that you have an Android platform installed.")

        val androidJar = File(platformRoot, "android.jar")
        val classpath = (configurations.compileClasspath.get().files +
                configurations.runtimeClasspath.get().files)

        val d8Name = if(isWindows) "d8.bat" else "d8"
        val d8FromSdk = File(sdk, "build-tools").listFiles()
            ?.sortedDescending()
            ?.map{ File(it, d8Name) }
            ?.firstOrNull{ it.exists() }
        val d8 = d8FromSdk?.absolutePath ?: d8Name

        val command = buildList{
            add(d8)
            addAll(listOf("--lib", androidJar.path))
            classpath.forEach{ addAll(listOf("--classpath", it.path)) }
            addAll(listOf("--min-api", "21"))
            addAll(listOf("--output", "${projectName}Android.jar"))
            add("${projectName}Desktop.jar")
        }

        val exitCode = ProcessBuilder(command)
            .directory(layout.buildDirectory.dir("libs").get().asFile)
            .inheritIO()
            .start()
            .waitFor()

        if(exitCode != 0) throw GradleException("d8 failed with exit code $exitCode")
    }
}

tasks.register<Jar>("deploy"){
    dependsOn(jarAndroid, tasks.jar)
    archiveFileName.set("$projectName.jar")

    val libs = layout.buildDirectory.dir("libs")
    from(provider{
        listOf(
            zipTree(libs.get().file("${projectName}Desktop.jar")),
            zipTree(libs.get().file("${projectName}Android.jar"))
        )
    })

    doLast{
        libs.get().file("${projectName}Android.jar").asFile.delete()
    }
}