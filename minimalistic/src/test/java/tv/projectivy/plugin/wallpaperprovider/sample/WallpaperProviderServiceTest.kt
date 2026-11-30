package tv.projectivy.plugin.wallpaperprovider.minimalistic

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URL
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper

class WallpaperProviderServiceTest {
    private fun withResponse(status: Int, location: String?, test: (URL) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            assertEquals("HEAD", exchange.requestMethod)
            if (location != null) exchange.responseHeaders.add("Location", location)
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
        server.start()
        try {
            test(URL("http://127.0.0.1:${server.address.port}/?random=1"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun providesSeveralDistinctRandomWallpapers() {
        val requestUrls = Collections.synchronizedList(mutableListOf<String>())

        val wallpapers = loadRandomWallpapers(6, true) { url ->
            requestUrls.add(url.toString())
            url.toString() to "wallpaper.jpg"
        }

        assertEquals(6, wallpapers.size)
        assertEquals(6, requestUrls.toSet().size)
        assertEquals(6, wallpapers.map { it.uri }.toSet().size)
    }

    @Test
    fun actionUriFollowsShowActionButtonSetting() {
        for (showActionButton in listOf(true, false)) {
            val wallpaper = loadRandomWallpapers(1, showActionButton) {
                "https://example.com/image.jpg" to "image.jpg"
            }.single()

            assertEquals(
                if (showActionButton) wallpaper.uri else null,
                wallpaper.actionUri
            )
        }
    }

    @Test
    fun cachePersistsUntilExpiryAndRespectsCountAndDurationChanges() {
        var stored: String? = null
        var time = 1_000L
        var fetches = 0
        fun cache() = WallpaperCache(
            read = { stored },
            write = { stored = it },
            now = { time },
            fetch = { count ->
                fetches++
                List(count) {
                    val uri = "https://example.com/$fetches/$it"
                    Wallpaper(uri = uri, title = "image $it", source = uri, author = "minimalistic-wallpaper.demolab.com")
                }
            }
        )

        val first = cache().get(2, 2)
        time += 60 * 60_000L
        assertEquals(first, cache().get(2, 2))
        assertEquals(1, fetches)
        cache().get(2, 1)
        assertEquals(2, fetches)
        cache().get(3, 1)
        assertEquals(3, fetches)
        time += 60 * 60_000L
        cache().get(3, 1)
        assertEquals(4, fetches)
    }

    @Test
    fun forceRefreshBypassesUnexpiredCache() {
        var stored: String? = null
        var fetches = 0
        val cache = WallpaperCache(
            read = { stored },
            write = { stored = it },
            now = { 1_000L },
            fetch = { count ->
                fetches++
                List(count) { Wallpaper(uri = "https://example.com/$fetches/$it") }
            }
        )

        val cached = cache.get(2, 2)
        val refreshed = cache.get(2, 2, forceRefresh = true)

        assertEquals(2, fetches)
        assertEquals(false, cached == refreshed)
    }

    @Test
    fun partialFetchesDoNotReuseStaleResults() {
        var stored: String? = null
        var fetches = 0
        var partial = false
        var time = 1_000L
        val cache = WallpaperCache(
            read = { stored },
            write = { stored = it },
            now = { time },
            fetch = { count ->
                fetches++
                List(if (partial) count - 1 else count) { Wallpaper(uri = "https://example.com/$fetches/$it") }
            }
        )
        cache.get(2, 1)
        val previous = stored
        time += 60 * 60_000L
        partial = true
        cache.get(2, 1)
        cache.get(2, 1)
        assertEquals(3, fetches)
        assertEquals(previous, stored)
    }

    @Test
    fun cacheRejectsInvalidSettingsAndFutureTimestamps() {
        var stored: String? = null
        var time = 2_000L
        var fetches = 0
        val cache = WallpaperCache(
            read = { stored },
            write = { stored = it },
            now = { time },
            fetch = { count ->
                fetches++
                List(count) { Wallpaper(uri = "https://example.com/$fetches/$it") }
            }
        )
        assertThrows(IllegalArgumentException::class.java) { cache.get(0, 1) }
        assertThrows(IllegalArgumentException::class.java) { cache.get(101, 1) }
        assertThrows(IllegalArgumentException::class.java) { cache.get(1, -1) }
        assertThrows(IllegalArgumentException::class.java) { cache.get(1, 0) }
        assertThrows(IllegalArgumentException::class.java) { cache.get(1, 8761) }
        cache.get(1, 1)
        time = 1_000L
        cache.get(1, 1)
        assertEquals(2, fetches)
        time += 8760 * 3_600_000L - 1
        cache.get(1, 8760)
        assertEquals(2, fetches)
        time++
        cache.get(1, 8760)
        assertEquals(3, fetches)
    }

    @Test
    fun usesRedirectUrlAndFilename() {
        withResponse(302, "https://example.com/images/yefedlger-eolyn.jpg") { url ->
            assertEquals(
                "https://example.com/images/yefedlger-eolyn.jpg" to "yefedlger-eolyn.jpg",
                resolveWallpaper(url)
            )
        }
    }

    @Test
    fun resolvesRelativeRedirectAndDecodesFilename() {
        withResponse(302, "/images/hello%20world.jpg?size=large") { url ->
            assertEquals(
                "http://127.0.0.1:${url.port}/images/hello%20world.jpg?size=large" to "hello world.jpg",
                resolveWallpaper(url)
            )
        }
    }

    @Test
    fun rejectsInvalidResponses() {
        for ((status, location) in listOf(
            200 to "https://example.com/image.jpg",
            302 to null,
            302 to "https://example.com/images/",
            302 to "file:///image.jpg",
            302 to "https://example.com/bad url.jpg"
        )) {
            withResponse(status, location) { url ->
                assertThrows(IOException::class.java) { resolveWallpaper(url) }
            }
        }
    }
}
