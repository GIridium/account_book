plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.account_book"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.example.account_book.uifixture"
        minSdk = 24
        targetSdk = 36
        versionCode = 20260917
        versionName = "2026.09.17-loop"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
    buildFeatures { compose = true }
    sourceSets.getByName("main") {
        java.setSrcDirs(emptyList<String>())
        res.setSrcDirs(listOf("../app/src/main/res"))
    }
}

kotlin.sourceSets.getByName("main").kotlin.apply {
        setSrcDirs(listOf("../app/src/main/java", "../app/src/uiFixture/kotlin"))
        include("com/example/account_book/ui/auth/LoginScreen.kt",
            "com/example/account_book/ui/auth/RegisterScreen.kt",
            "com/example/account_book/ui/auth/AuthInputValidation.kt",
            "com/example/account_book/ui/auth/VerificationScreen.kt",
            "com/example/account_book/ui/auth/PasswordRecoveryScreen.kt",
            "com/example/account_book/ui/auth/BrandLogo.kt",
            "com/example/account_book/ui/auth/AuthVisualFixtureActivity.kt",
            "com/example/account_book/ui/theme/**")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation("com.airbnb.android:lottie-compose:6.6.0")
}
