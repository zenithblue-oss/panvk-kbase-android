// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.nio.file.Files

/** Made-up games and files. No network, nothing from an account. */
class StorePagesTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()

    // ---- covers ------------------------------------------------------------------------------------------------

    @Test fun coversOnlyFromTheStores() {
        for (good in listOf("https://images-1.gog.com/ab.jpg", "https://images-4.gog-statics.com/ab.jpg", "https://cdn1.epicgames.com/offer/a/b?w=640&resize=1",
            SteamGames.coverAddresses("440")[0], SteamGames.coverAddresses("440")[1], "https://CDN1.epicgames.com:443/a")) assertTrue(good, coverAllowed(good))
        for (bad in listOf("", "x", "http://cdn1.epicgames.com/a", "file:///data/a", "https://evil.org/a", "https://epicgames.com/a", "https://a.cdn1.epicgames.com/a",
            "https://cdn1.epicgames.com.evil.org/a", "https://evilcdn1.epicgames.com/a", "https://cdn1.epicgames.com@evil.org/a", "https://u:p@cdn1.epicgames.com/a",
            "https://cdn1.epicgames.com:8443/a", "https://images-5.gog.com/a", "https://evil.org/cdn1.epicgames.com/a", "https://evil.org#@cdn1.epicgames.com/a"))
            assertFalse(bad, coverAllowed(bad))
        for (bad in listOf("", "0", "../440", "440/../..", "44a", "12345678901")) assertTrue(bad, SteamGames.coverAddresses(bad).isEmpty())
    }

    @Test fun coverSizes() {
        assertEquals(1, coverSample(639, 361))
        assertEquals(2, coverSample(1280, 720))
        assertEquals(4, coverSample(2560, 1440))
        for ((w, h) in listOf(0 to 10, -1 to -1, 100_000 to 100_000)) assertNull(coverSample(w, h))
    }

    @Test fun oldCoversGoFirst() {
        val dir = tmp.newFolder("covers")
        for (i in 1..5) File(dir, "$i").apply { writeBytes(ByteArray(10)); setLastModified(i * 100_000L) }
        Covers.trim(dir, 30)
        assertEquals(setOf("3", "4", "5"), dir.list()!!.toSet())
    }

    @Test fun addressesOfTheStores() {
        val gog = GogApi.parseGames("""{"totalPages":1,"products":[{"id":1,"title":"A","image":"//images-2.gog.com/ab12","isGame":true,"worksOn":{"Windows":true}},
            {"id":2,"title":"B","isGame":true,"worksOn":{"Windows":true}}]}""").first
        assertEquals(listOf("https://images-2.gog.com/ab12_product_card_v2_mobile_slider_639.jpg", ""), gog.map { it.image })
        val tall = """{"type":"DieselGameBoxTall","url":"https://cdn1.epicgames.com/tall"}"""
        val epic = EpicApi.parseTitles("""{"c1":{"title":"A","keyImages":[$tall,{"type":"DieselGameBox","url":"https://cdn1.epicgames.com/wide"}]},
            "c2":{"title":"B","keyImages":[$tall]},"c3":{"title":"C"}}""", listOf("1", "2", "3").map { EpicAsset("a$it", "n", "c$it") })
        assertEquals(listOf("wide", "tall", "").map { if (it.isEmpty()) "" else "https://cdn1.epicgames.com/$it?w=480&resize=1&quality=medium" }, epic.map { it.image })
    }

    // ---- lists -------------------------------------------------------------------------------------------------

    private fun local(id: String, title: String, installed: Boolean) = StoreGame("gog", id, title, "b", "1", "l", "en", installed, emptyList())
    private val owned = listOf(StoreTitle("1", "Rust & Rain"), StoreTitle("2", "Ironwood"), StoreTitle("3", "Iron Harbour 2"))
    private val here = listOf(local("2", "Ironwood", true), local("9", "Old Game", false))
    private fun ids(filter: GameFilter, search: String = "") = storeEntries(owned, here, filter, search).map { it.id }

    @Test fun filter() {
        assertEquals("device first, each game once", listOf("2", "9", "1", "3"), ids(GameFilter.ALL))
        assertEquals(listOf("2"), ids(GameFilter.INSTALLED))
        assertEquals("a paused one is not installed", listOf("9", "1", "3"), ids(GameFilter.NOT_INSTALLED))
        assertEquals("without the list of the account", listOf("2", "9"), storeEntries(emptyList(), here, GameFilter.ALL, "").map { it.id })
        assertEquals(owned[1], storeEntries(owned, here, GameFilter.INSTALLED, "").single().owned)
    }

    @Test fun gamesOfTheStoresOwnProgram() {
        val client = listOf(SteamGame("2", "By Steam", 5, true, null), SteamGame("3", "Iron Harbour 2", 5, false, 0.5f), SteamGame("7", "Only here", 5, true, null))
        val all = storeEntries(owned, here, GameFilter.ALL, "", client)
        assertEquals("each game once, PanPlay's own copy wins", listOf("2", "9", "3", "7", "1"), all.map { it.id })
        assertNull(all[0].client)
        assertEquals(owned[2], all[2].owned)
        assertEquals(listOf("2", "7"), storeEntries(owned, here, GameFilter.INSTALLED, "", client).map { it.id })
    }

    @Test fun search() {
        assertEquals(listOf("2", "3"), ids(GameFilter.ALL, " IRON "))
        assertEquals("every word, any order", listOf("3"), ids(GameFilter.ALL, "2 iron"))
        assertEquals(listOf("3"), ids(GameFilter.NOT_INSTALLED, "iron"))
        assertTrue(ids(GameFilter.ALL, "nothing").isEmpty())
    }

    @Test fun buttonFollowsTheQueueFirst() {
        fun load(s: LoadState) = Download("gog", owned[0], s)
        val steam = SteamGame("7", "Steam", 5, true, null)
        val all = listOf(StoreEntry(owned[0], null), StoreEntry(owned[0], here[0]), StoreEntry(owned[0], here[1]), StoreEntry(null, null, steam))
        for (e in all) {
            for (s in listOf(LoadState.RUNNING, LoadState.WAITING)) assertEquals(TileAction.PAUSE, actionOf(e, load(s)))
            for (s in listOf(LoadState.PAUSED, LoadState.FAILED)) assertEquals(TileAction.CONTINUE, actionOf(e, load(s)))
            assertEquals(actionOf(e, null), actionOf(e, load(LoadState.DONE)))
        }
        assertEquals(listOf("Continue", "Try again"), listOf(LoadState.PAUSED, LoadState.FAILED).map { goOnText(load(it)) })
        assertEquals(listOf(TileAction.INSTALL, TileAction.PLAY, TileAction.CONTINUE, TileAction.PLAY_CLIENT), all.map { actionOf(it, null) })
        assertEquals(TileAction.WHY, actionOf(StoreEntry(StoreTitle("5", "Blocked", blocked = true), null), null))
    }

    @Test fun searchIgnoresCaseAndAccents() {
        for (s in listOf("", "  ", "pokemon", "POKÉMON", "edition  poke", "é")) assertTrue(s, found(s, "Pokémon: Édition İstanbul"))
        assertTrue("letters and accents apart", found("Pokémon", "Poke\u0301mon"))
        assertTrue(found("istanbul", "Pokémon: Édition İstanbul"))
        for (s in listOf("pokemon 2", "x")) assertFalse(s, found(s, "Pokémon: Édition İstanbul"))
    }

    @Test fun texts() {
        assertEquals(listOf("Signed in", "Signed in, 1 game", "Signed in, 34 games"), listOf(-1, 1, 34).map { storeState(true, it, null) })
        assertEquals("whatever was counted before", "Not signed in", storeState(false, 3, null))
        assertEquals(listOf("Steam not installed", "Steam installed, 2 games", "Steam installed, 0 games", "Signed in, 5 games"),
            listOf(storeState(null, -1, null), storeState(null, -1, 2), storeState(false, -1, 0), storeState(true, 5, 2)))
        assertTrue("no connection" in listError(UnknownHostException("host"), "GOG").lowercase())
        assertFalse("nothing about a download", "Continue" in listError(IOException("x"), "GOG"))
        assertEquals(listOf("900 MiB", "${"%.1f".format(1.5)} GiB"), listOf(900L shl 20, 1536L shl 20).map(::sizeText))
        assertEquals("text", listError(UserMessage("text"), "GOG"))
        assertEquals(listOf("…", "Installed", "Not installed", "Loading 42 %", "Loading"),
            listOf(steamState(null, null), steamState(true, null), steamState(false, null), steamState(false, "Loading" to 0.42f), steamState(null, "Loading" to null)))
    }

    @Test fun installedGameStaysWithoutTheListOfTheAccount() =
        assertEquals("also when the account's list leaves it out", listOf("2", "9", "1"), storeEntries(owned.take(1), here, GameFilter.ALL, "").map { it.id })

    @Test fun demoIsOffByItself() = assertTrue(!StoreDemo.on && StoreDemo.shortcuts().isEmpty())

    // ---- Steam -------------------------------------------------------------------------------------------------

    private fun acf(id: String, name: String = "Made-up Game", flags: Int = 4, more: String = "") =
        "\"AppState\"\n{\n\t\"appid\"\t\t\"$id\"\n\t\"name\"\t\t\"$name\"\n\t\"StateFlags\"\t\t\"$flags\"\n\t\"SizeOnDisk\"\t\t\"5000\"\n$more" +
            "\t\"UserConfig\"\n\t{\n\t\t\"name\"\t\t\"inner\"\n\t}\n}\n"

    @Test fun manifest() {
        val g = SteamGames.parse("440", acf("440", "The \\\"Best\\\" Game"))!!
        assertEquals(listOf("440", "The \"Best\" Game", 5000L, true, null), listOf(g.id, g.name, g.size, g.ready, g.progress))
        val part = SteamGames.parse("440", acf("440", flags = 1026, more = "\"BytesToDownload\" \"400\" \"BytesDownloaded\" \"100\"\n"))!!
        assertFalse(part.ready)
        assertEquals(0.25f, part.progress)
        assertEquals("Not finished, 25 %", stateOf(StoreEntry(null, null, part)))
        assertEquals("App 440", SteamGames.parse("440", acf("440", "\u0007\u202e"))!!.name)
    }

    @Test fun brokenManifest() {
        val good = acf("440")
        for (n in 0 until good.trimEnd().length) assertNull("cut off at $n", SteamGames.parse("440", good.take(n)))
        for (bad in listOf("", "{", "}", "\"a\"", "AppState { }", "$good}", "\u0000\u0001", "\"a\\")) assertNull(bad, SteamGames.parse("440", bad))
        assertNull("no recursion", SteamGames.parse("440", "\"a\"{".repeat(200_000)))
        val odd = SteamGames.parse("440", acf("440").replace("5000", "-7").replace("\"4\"", "\"x\""))!!
        assertEquals(0L to false, odd.size to odd.ready)
    }

    @Test fun hostileManifest() {
        for (id in listOf("../../x", "440 -applaunch 1", "0", "", "-1", "４４０")) assertNull(id, SteamGames.parse(id, acf(id)))
        assertNull("another game", SteamGames.parse("440", acf("441")))
        assertNull("not a game", SteamGames.parse("228980", acf("228980")))
        val g = SteamGames.parse("440", acf("440", more = "\"installdir\" \"..\\\\..\\\\..\\\\data\"\n\"LastOwner\" \"76561190000000000\"\n"))!!
        assertEquals("only the number goes to Steam", "-silent -applaunch 440", SteamGames.shortcut(Shortcut("s", "Steam", "C:\\steam.exe", args = "-silent"), g, "n").args)
        assertEquals("-applaunch 440", SteamGames.shortcut(Shortcut("s", "Steam", "C:\\steam.exe"), g, "n").args)
    }

    @Test fun theIconOfSteamIsNotTheIconOfAGame() {
        val steam = Shortcut("s", "Steam", "C:\\Program Files (x86)\\Steam\\Steam.exe", args = "-silent", icon = "s.png")
        assertEquals("s.png", ShortcutStore.iconName(steam))
        val game = SteamGames.shortcut(steam, SteamGames.parse("440", acf("440"))!!, "n").copy(icon = "n.png")
        assertNull(ShortcutStore.iconName(game))
        assertNull("a copy of it", ShortcutStore.iconName(ShortcutStore.copyOf(game, "c", "n.png")))
        for (store in listOf("", "epic", "gog", "steam")) assertEquals("x.png", ShortcutStore.iconName(Shortcut("x", "Game", "/data/game/Game.exe", store = store, icon = "x.png")))
        for (none in listOf("auto", "none")) assertNull(ShortcutStore.iconName(steam.copy(icon = none)))
    }

    @Test fun library() {
        val steam = tmp.newFolder("Steam")
        assertTrue(SteamGames.list(steam).isEmpty())
        val apps = File(steam, "steamapps").apply { mkdirs() }
        File(apps, "appmanifest_20.acf").writeText(acf("20", "Zephyr"))
        File(apps, "appmanifest_10.acf").writeText(acf("10", "Alba"))
        File(apps, "appmanifest_30.acf.tmp").writeText(acf("30"))
        File(apps, "appmanifest_40.acf").writeText(acf("40") + " ".repeat(2 shl 20))
        File(apps, "appmanifest_50.acf").mkdirs()
        val outside = tmp.newFile("outside.acf").apply { writeText(acf("60")) }
        Files.createSymbolicLink(File(apps, "appmanifest_60.acf").toPath(), outside.toPath())
        assertEquals(listOf("Alba", "Zephyr"), SteamGames.list(steam).map { it.name })
    }

    @Test fun coverOfTheClient() {
        val steam = tmp.newFolder("Steam")
        val cache = File(steam, "appcache/librarycache").apply { mkdirs() }
        assertNull(SteamGames.localCover(steam, "10"))
        val old = File(cache, "10_header.jpg").apply { writeText("x") }
        assertEquals(old, SteamGames.localCover(steam, "10"))
        val new = File(cache, "10/abcdef/library_header.jpg").apply { parentFile!!.mkdirs(); writeText("x") }
        assertEquals(new, SteamGames.localCover(steam, "10"))
        assertNull(SteamGames.localCover(steam, ".."))
    }
}
