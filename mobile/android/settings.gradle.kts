pluginManagement {
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "com.android.application") {
                useModule("com.android.tools.build:gradle:${requested.version}")
            }
        }
    }
    repositories {
        google()
        if (System.getenv("BOOM_CENTRAL_ALTERNATE") == "1") {
            maven { url = uri("https://repo1.maven.org/maven2/") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (System.getenv("BOOM_CENTRAL_ALTERNATE") == "1") {
            maven { url = uri("https://repo1.maven.org/maven2/") }
        }
        mavenCentral()
    }
}
rootProject.name = "BoomControl"
include(":app")
