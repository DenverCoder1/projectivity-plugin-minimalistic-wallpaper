package tv.projectivy.plugin.wallpaperprovider.minimalistic

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import tv.projectivy.plugin.wallpaperprovider.api.WallpaperType

class WallpaperProviderServiceTest {
    @Test
    fun requestsJsonBatchAndRemovesDuplicateWallpapers() {
        var requestUrl: URL? = null
        val wallpapers = loadRandomWallpapers(2, true) { url ->
            requestUrl = url
            """
                {
                  "wallpapers": [
                    {"filename": "one.jpg", "author": "Artist One", "title": "First Image", "source_url": "https://example.com/one.jpg"},
                    {"filename": "one.jpg", "author": "Artist One", "title": "First Image", "source_url": "https://example.com/one.jpg"},
                    {"filename": "two.jpg", "author": "Artist Two", "title": "Second Image", "source_url": "https://example.com/two.jpg"}
                  ]
                }
            """.trimIndent()
        }

        assertTrue(requestUrl.toString().contains("random="))
        assertTrue(requestUrl.toString().contains("response=json"))
        assertTrue(requestUrl.toString().contains("count=2"))
        assertEquals(2, wallpapers.size)
        assertEquals(2, wallpapers.map { it.uri }.toSet().size)
        assertEquals(listOf("First Image", "Second Image"), wallpapers.map { it.title })
        assertEquals("Artist One", wallpapers.first().author)
        assertEquals("https://example.com/one.jpg", wallpapers.first().uri)
        assertEquals(WallpaperType.IMAGE, wallpapers.first().type)
        assertEquals(
            "https://minimalistic-wallpaper.demolab.com/#one.jpg",
            wallpapers.first().source
        )
    }

    @Test
    fun usesCollectionFallbackWhenPrimaryApiFails() {
        val requestUrls = mutableListOf<URL>()
        val fallbackResponse = """
            [
              {"name": "fallback-one.jpg", "download_url": "https://example.com/fallback-one.jpg"},
              {"name": "fallback-one.jpg", "download_url": "https://example.com/fallback-one.jpg"},
              {"name": "fallback-two.jpg", "download_url": "https://example.com/fallback-two.jpg"}
            ]
        """.trimIndent()

        val wallpapers = loadRandomWallpapers(2, false, onPrimaryFailure = {}) { url ->
            requestUrls.add(url)
            if (url.host == "minimalistic-wallpaper.demolab.com") {
                throw IOException("Primary API unavailable")
            }
            fallbackResponse
        }

        assertEquals(2, requestUrls.size)
        assertEquals("cdn.jsdelivr.net", requestUrls.last().host)
        assertEquals(
            "/gh/DenverCoder1/minimalistic-wallpaper-collection@main/api/generated/images.json",
            requestUrls.last().path
        )
        assertEquals(2, wallpapers.size)
        assertEquals(2, wallpapers.map { it.uri }.toSet().size)
        assertTrue(wallpapers.all { it.actionUri == null })
        assertTrue(wallpapers.all { it.title?.startsWith("fallback-") == true })
    }

    @Test
    fun usesCollectionFallbackWhenPrimaryResponseIsInvalid() {
        val fallbackResponse =
            """[{"name":"fallback.jpg","download_url":"https://example.com/fallback.jpg"}]"""

        val wallpapers = loadRandomWallpapers(1, false, onPrimaryFailure = {}) { url ->
            if (url.host == "minimalistic-wallpaper.demolab.com") "{}" else fallbackResponse
        }

        assertEquals("fallback.jpg", wallpapers.single().title)
    }

    @Test
    fun actionUriFollowsShowActionButtonSetting() {
        val response = """{"wallpapers":[{"filename":"image.jpg","author":"Artist","title":"Image","source_url":"https://example.com/image.jpg"}]}"""
        for (showActionButton in listOf(true, false)) {
            val wallpaper = loadRandomWallpapers(1, showActionButton) {
                response
            }.single()

            assertEquals(
                if (showActionButton) wallpaper.source else null,
                wallpaper.actionUri
            )
        }
    }

    @Test
    fun encodesFilenameInSourceAndUsesPageForActionUri() {
        val response =
            """{"wallpapers":[{"filename":"a name#1.png","author":"Artist","title":"Encoded","source_url":"https://example.com/image.png"}]}"""

        val wallpaper = loadRandomWallpapers(1, true) { response }.single()

        assertEquals(
            "https://minimalistic-wallpaper.demolab.com/#a%20name%231.png",
            wallpaper.source
        )
        assertEquals("https://example.com/image.png", wallpaper.uri)
        assertEquals(wallpaper.source, wallpaper.actionUri)
    }

    @Test
    fun migratesCachedPageUriToImageUriWithoutFetching() {
        var stored: String? = """
            {"fetchedAt":1000,"wallpapers":[{"uri":"https://minimalistic-wallpaper.demolab.com/#image.jpg","title":"Image","source":"https://example.com/image.jpg","author":"Artist"}]}
        """.trimIndent()
        val cache = WallpaperCache(
            read = { stored },
            write = { stored = it },
            now = { 1_000L },
            fetch = { throw AssertionError("Cache should not fetch") }
        )

        val wallpaper = cache.get(1, 1).single()

        assertEquals("https://example.com/image.jpg", wallpaper.uri)
        assertEquals("https://minimalistic-wallpaper.demolab.com/#image.jpg", wallpaper.source)
        assertEquals("Image", wallpaper.title)
        assertEquals("Artist", wallpaper.author)
        assertEquals(wallpaper, cache.get(1, 1).single())
        assertEquals(wallpaper.source, wallpaper.withActionButton(true).actionUri)
        assertEquals(null, wallpaper.withActionButton(false).actionUri)
    }

    @Test
    fun actionButtonUsesImageWhenSourceIsUnavailable() {
        val wallpaper = Wallpaper(uri = "https://example.com/image.jpg")

        assertEquals(wallpaper.uri, wallpaper.withActionButton(true).actionUri)
        assertEquals(null, wallpaper.withActionButton(false).actionUri)
    }

    @Test
    fun fetchesJsonResponseWithGet() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val response = """{"wallpapers":[]}"""
        server.createContext("/") { exchange ->
            assertEquals("GET", exchange.requestMethod)
            val bytes = response.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            assertEquals(
                response,
                fetchWallpaperJson(URL("http://127.0.0.1:${server.address.port}/?response=json"))
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun rejectsUnsuccessfulApiResponses() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        server.start()
        try {
            assertThrows(IOException::class.java) {
                fetchWallpaperJson(URL("http://127.0.0.1:${server.address.port}/"))
            }
        } finally {
            server.stop(0)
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
                    Wallpaper(
                        uri = uri,
                        title = "image $it",
                        source = "https://example.com/source/$fetches/$it",
                        author = "Artist $it"
                    )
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

}
