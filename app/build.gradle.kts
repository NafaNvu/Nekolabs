plugins { id("com.android.application") }

android {
    namespace = "nafa.nekolabs.launcher"
    compileSdk = 35
    defaultConfig {
        applicationId = "nafa.nekolabs.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }
    signingConfigs {
        System.getenv("KEYSTORE_FILE")?.let { path ->
            getByName("debug") { storeFile = file(path) }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
