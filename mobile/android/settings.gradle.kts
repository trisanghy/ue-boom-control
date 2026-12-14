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
        // All routes remain configured for offline cache lookup. Changing the
        // order on a network retry avoids a failing Central endpoint.
        val routes = listOf("https://repo.maven.apache.org/maven2/",
            "https://repo1.maven.org/maven2/",
            "https://maven-central.storage-download.googleapis.com/maven2/")
        val preferred = System.getenv("BOOM_CENTRAL_ROUTE")?.toIntOrNull()?.coerceIn(0, 2) ?: 0
        for (url in listOf(routes[preferred]) + routes.filterIndexed { index, _ -> index != preferred }) {
            maven { setUrl(url) }
        }
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // All routes remain configured for offline cache lookup. Changing the
        // order on a network retry avoids a failing Central endpoint.
        val routes = listOf("https://repo.maven.apache.org/maven2/",
            "https://repo1.maven.org/maven2/",
            "https://maven-central.storage-download.googleapis.com/maven2/")
        val preferred = System.getenv("BOOM_CENTRAL_ROUTE")?.toIntOrNull()?.coerceIn(0, 2) ?: 0
        for (url in listOf(routes[preferred]) + routes.filterIndexed { index, _ -> index != preferred }) {
            maven { setUrl(url) }
        }
    }
}
rootProject.name = "BoomControl"
include(":app")
