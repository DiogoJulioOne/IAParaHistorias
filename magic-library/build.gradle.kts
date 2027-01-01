plugins {
    id("com.android.library")
}

android {
    namespace = "br.com.iaparahistorias.magic"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
}

dependencies {
    implementation(project(":core"))
    api("androidx.room:room-runtime:2.8.4")
}
