// Same Android Gradle Plugin / Kotlin setup NewPipe uses (AGP 9 has Kotlin built in;
// the classpath line pins the Kotlin compiler version).
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
//    id("com.android.application") version "9.5.2" apply false
    id("com.android.application") version "9.1.0" apply false
}
