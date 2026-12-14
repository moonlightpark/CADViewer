plugins {
    id("com.android.application") version "8.13.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
}

// The project folder is cloud-synced, which duplicates files inside build output ("name 2.xml")
// and breaks resource merging, so build output lives outside it.
allprojects {
    layout.buildDirectory.set(File(System.getProperty("user.home"), "Library/Caches/AndroidCADViewer-build/${project.name}"))
}
