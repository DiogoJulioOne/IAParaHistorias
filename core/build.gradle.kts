plugins {
    id("com.android.library")
}

android {
    namespace = "br.com.iaparahistorias.core"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
