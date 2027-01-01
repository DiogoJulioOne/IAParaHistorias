plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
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
        versionCode = providers.gradleProperty("releaseCode").orNull?.toInt() ?: 23
        versionName = providers.gradleProperty("releaseName").getOrElse("3.3.2")
    }
}
dependencies {
    implementation(project(":core"))
    implementation(project(":magic-library"))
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
    add("kspAndroidTest", "androidx.room:room-compiler:2.8.4")
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
