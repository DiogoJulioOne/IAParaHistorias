plugins {
    id("com.android.application") version "9.3.3"
    id("com.google.devtools.ksp") version "2.3.7"
}
android {
    namespace = "br.com.iaparahistorias"
    compileSdk = 37
    sourceSets.getByName("androidTest").assets.srcDir("schemas")
    defaultConfig {
        applicationId = "br.com.iaparahistorias"
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = providers.gradleProperty("releaseCode").orNull?.toInt() ?: 14
        versionName = providers.gradleProperty("releaseName").getOrElse("3.1.0")
    }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("org.json:json:20250517")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    implementation("androidx.activity:activity-ktx:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
