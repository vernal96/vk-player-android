plugins {
	id("com.android.application")
	id("org.jetbrains.kotlin.android")
	id("org.jetbrains.kotlin.plugin.compose")
}

val releaseStoreFile = System.getenv("ANDROID_SIGNING_STORE_FILE")
val releaseStorePassword = System.getenv("ANDROID_SIGNING_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("ANDROID_SIGNING_KEY_ALIAS")
val releaseKeyPassword = System.getenv("ANDROID_SIGNING_KEY_PASSWORD")
val hasReleaseSigning = listOf(
	releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
).all { !it.isNullOrBlank() }

android {
	namespace = "dev.vernal.vkplayer"
	compileSdk = 35

	defaultConfig {
		applicationId = "dev.vernal.vkplayer"
		minSdk = 26
		targetSdk = 35
		versionCode = 31
		versionName = "0.12.5"
		testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

	}

	signingConfigs {
		if (hasReleaseSigning) {
			create("stableRelease") {
				storeFile = file(releaseStoreFile!!)
				storePassword = releaseStorePassword
				keyAlias = releaseKeyAlias
				keyPassword = releaseKeyPassword
			}
		}
	}

	buildTypes {
		getByName("release") {
			if (hasReleaseSigning) {
				signingConfig = signingConfigs.getByName("stableRelease")
			}
			isMinifyEnabled = false
		}
	}

	buildFeatures {
		compose = true
		buildConfig = true
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_17
		targetCompatibility = JavaVersion.VERSION_17
	}
	kotlinOptions { jvmTarget = "17" }
	packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
	val composeBom = platform("androidx.compose:compose-bom:2025.08.00")
	implementation(composeBom)
	implementation("androidx.compose.ui:ui")
	implementation("androidx.compose.ui:ui-tooling-preview")
	implementation("androidx.compose.material3:material3")
	implementation("androidx.compose.material:material-icons-extended")
	implementation("androidx.activity:activity-compose:1.10.1")
	implementation("androidx.core:core-ktx:1.16.0")
	implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
	implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

	implementation("androidx.media3:media3-exoplayer:1.7.1")
	implementation("androidx.media3:media3-session:1.7.1")
	implementation("androidx.media3:media3-exoplayer-hls:1.7.1")
	implementation("androidx.media3:media3-exoplayer-dash:1.7.1")
	implementation("androidx.media3:media3-datasource-okhttp:1.7.1")
	implementation("androidx.media3:media3-ui:1.7.1")
	implementation("androidx.webkit:webkit:1.13.0")
	implementation("com.google.guava:guava:33.4.8-android")

	implementation("com.squareup.okhttp3:okhttp:4.12.0")
	implementation("io.coil-kt:coil-compose:2.7.0")

	debugImplementation("androidx.compose.ui:ui-tooling")
	androidTestImplementation("androidx.test:runner:1.6.2")
	androidTestImplementation("androidx.test:rules:1.6.1")
	androidTestImplementation("androidx.test.ext:junit:1.2.1")
	androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
	testImplementation("junit:junit:4.13.2")
	testImplementation("org.json:json:20240303")
	testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
