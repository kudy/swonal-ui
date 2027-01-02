package com.swonal.kiosk.server

import android.content.Context
import android.content.SharedPreferences
import com.swonal.kiosk.layout.OwnScreen
import com.swonal.kiosk.layout.TestLayouts
import com.swonal.kiosk.net.SwonalPreferences
import com.swonal.kiosk.net.SwonalRepository
import com.swonal.kiosk.net.SyncMode
import com.swonal.kiosk.util.IdleActivityTracker
import com.swonal.kiosk.util.MemoryPreferences
import com.swonal.kiosk.util.PlaintextTestCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** `/api/layouts` on the kiosk's own server, and what a change does to the picker and the picked layout. */
class LayoutLibraryApiTest {

    init {
        IdleActivityTracker.clock = { System.nanoTime() / 1_000_000L }
    }

    private lateinit var tempDir: File
    private lateinit var scope: CoroutineScope
    private lateinit var prefs: SwonalPreferences
    private lateinit var repo: SwonalRepository
    private lateinit var server: EmbeddedSwonalServer
    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    @BeforeEach
    fun setUp() {
        tempDir = Files.createTempDirectory("swonal-layout-api-").toFile()
        val stored = MemoryPreferences()
        val ctx = object : android.content.ContextWrapper(null) {
            override fun getFilesDir(): File = tempDir
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = stored
            override fun getApplicationContext(): Context = this
        }
        prefs = SwonalPreferences(ctx)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        repo = SwonalRepository(prefs = prefs, scope = scope, localDbPath = ":memory:", secretCipherOverride = PlaintextTestCipher)
        server = EmbeddedSwonalServer(repo = repo, port = 0, mediaDir = File(tempDir, "media"), webAssetOpener = { null }, mediaAssetOpener = { null })
        server.startServer()
    }

    @AfterEach
    fun tearDown() {
        server.stopServer()
        scope.cancel()
        repo.localDb.close()
        tempDir.deleteRecursively()
    }

    private data class Reply(val status: Int, val body: JsonObject, val etag: String?) {
        fun text(key: String) = body[key]?.jsonPrimitive?.content
        fun flag(key: String) = body.getValue(key).jsonPrimitive.boolean
    }

    private fun call(
        method: String,
        path: String,
        file: String? = null,
        type: String = "application/json",
        headers: Map<String, String> = emptyMap()
    ): Reply {
        val body = file?.let { Json.encodeToString(JsonObject.serializer(), buildJsonObject { put("json", it) }) }
        val req = Request.Builder().url("http://127.0.0.1:${server.listeningPort}/api/layouts$path")
            .method(method, body?.toRequestBody(type.toMediaType()))
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val obj = if (text.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(text).jsonObject
            return Reply(resp.code, obj, resp.header("ETag"))
        }
    }

    private fun listed() = repo.uiStateFlow.value.layoutLibrary.map { it.id }

    @Test
    fun `a file is stored, listed, replaced and deleted, by the version rule`() {
        val file = TestLayouts.named("mine", "Mine")
        val made = call("PUT", "/mine", file)
        assertEquals(201, made.status, made.body.toString())
        assertTrue(made.flag("changed") && made.flag("drawn"))
        assertEquals(listOf("mine"), listed())

        assertEquals(false, call("PUT", "/mine", file).flag("changed"))
        val conflict = call("PUT", "/mine", TestLayouts.named("mine", "Other"))
        assertEquals(409 to "version_conflict", conflict.status to conflict.text("code"))
        assertEquals(200, call("PUT", "/mine", TestLayouts.named("mine", "Other", 2)).status)

        val list = call("GET", "")
        assertEquals(24, list.body.getValue("maxLayouts").jsonPrimitive.int)
        assertEquals("\"layouts-2\"", list.etag)
        assertEquals(304, call("GET", "", headers = mapOf("If-None-Match" to list.etag!!)).status)
        assertEquals("Other", call("GET", "/mine").body.getValue("layout").jsonObject.getValue("name").jsonPrimitive.content)

        val gone = call("DELETE", "/mine")
        assertEquals(200, gone.status)
        assertEquals(JsonNull, gone.body.getValue("layout").jsonObject.getValue("json"))
        assertEquals(emptyList<String>(), listed())
        assertEquals(false, call("DELETE", "/mine").flag("changed"))
        assertEquals(409, call("PUT", "/mine", TestLayouts.named("mine", "Other", 2)).status)
        assertEquals(200, call("PUT", "/mine", TestLayouts.named("mine", "Other", 3)).status)
    }

    @Test
    fun `a bad file is refused with the checker's sentences, and nothing is stored`() {
        val bad = call("PUT", "/mine", TestLayouts.named("mine").replace("\"weight-steps\"", "\"weight-stepz\""))
        assertEquals(400 to "invalid", bad.status to bad.text("code"), bad.body.toString())
        assertTrue(bad.body.getValue("reasons").jsonArray.isNotEmpty())
        assertTrue("weight-stepz" in bad.body.getValue("warnings").toString())
        assertEquals("reserved", call("PUT", "/flow", TestLayouts.named("flow", version = 9)).text("code"))
        assertEquals("reserved", call("DELETE", "/standard").text("code"))
        assertEquals("id_mismatch", call("PUT", "/other", TestLayouts.named("mine")).text("code"))
        assertEquals("bad_request", call("PUT", "/mine", TestLayouts.named("mine"), type = "text/plain").text("code"))
        assertEquals(404, call("GET", "/mine").status)
        assertEquals(404, call("DELETE", "/mine").status)
        assertEquals(emptyList<String>(), listed())
    }

    @Test
    fun `a correct file the app can't draw yet is stored, says so, and can't be picked`() {
        val r = call("PUT", "/low", TestLayouts.notDrawn("low"))
        assertEquals(201, r.status, r.body.toString())
        assertEquals(false, r.flag("drawn"))
        assertTrue("low" in r.text("notDrawnBecause")!!)
        assertTrue(repo.uiStateFlow.value.layoutLibrary.single().notYet)
        // The answer keeps the checker's own marks.
        assertTrue("`low`" in r.text("notDrawnBecause")!!)
        val checked = call("POST", "/validate", TestLayouts.notDrawn("low"))
        assertTrue(checked.flag("ok"))
        assertEquals(false, checked.flag("drawn"))
    }

    @Test
    fun `validate stores nothing`() {
        assertTrue(call("POST", "/validate", TestLayouts.named("mine")).flag("drawn"))
        assertEquals(false, call("POST", "/validate", "{}").flag("ok"))
        assertEquals(0, call("GET", "").body.getValue("layouts").jsonArray.size)
    }

    @Test
    fun `at most 24 layouts`() {
        (1..24).forEach { assertEquals(201, call("PUT", "/l$it", TestLayouts.named("l$it")).status) }
        assertEquals("library_full", call("PUT", "/l25", TestLayouts.named("l25")).text("code"))
    }

    /** The home server holds no layouts yet. */
    @Test
    fun `it stays writable in server sync mode`() {
        prefs.syncMode = SyncMode.SERVER_SYNC
        assertEquals(201, call("PUT", "/mine", TestLayouts.named("mine")).status)
        assertEquals(200, call("DELETE", "/mine").status)
    }

    @Test
    fun `a pick takes the library as it is now`() {
        call("PUT", "/mine", TestLayouts.named("mine"))
        assertTrue(repo.pickLayout("mine"))
        assertEquals("mine", prefs.ownLayout.wanted()?.id)
        assertTrue(repo.pickLayout("flow"))
        assertNull(prefs.ownLayout.pickedId)
        assertEquals("flow", prefs.workoutScreenLayoutId)
        call("DELETE", "/mine")
        assertEquals(false, repo.pickLayout("mine"))
        assertNull(prefs.ownLayout.pickedId)
        assertEquals("flow", prefs.workoutScreenLayoutId)
    }

    @Test
    fun `an older library never replaces a newer one`() {
        val newer = listOf(TestLayouts.entry("mine", "Newer"))
        repo.publishLayouts(5, newer)
        // A refresh that read earlier and finishes later.
        repo.publishLayouts(4, listOf(TestLayouts.entry("mine", "Older")))
        assertEquals(newer, repo.uiStateFlow.value.layoutLibrary)
    }

    @Test
    fun `the revision doesn't go down when old tombstones are forgotten`() {
        val most = com.swonal.kiosk.layout.LayoutLibraryRules.MAX_TOMBSTONES
        (1..most + 2).forEach {
            call("PUT", "/l$it", TestLayouts.named("l$it"))
            call("DELETE", "/l$it")
        }
        val library = kotlinx.coroutines.runBlocking { repo.layoutLibraryStore.snapshot() }
        assertEquals((3..most + 2).map { "l$it" }.toSet(), library.layouts.map { it.id }.toSet(), "the newest are kept")
        assertEquals(2L * (most + 2), library.revision)
    }

    @Test
    fun `the picked layout's copy follows what is uploaded and deleted`() {
        assertEquals(201, call("PUT", "/mine", TestLayouts.named("mine", "Mine")).status)
        prefs.ownLayout.pick("mine", TestLayouts.named("mine", "Mine"))
        assertEquals(200, call("PUT", "/mine", TestLayouts.named("mine", "Two", 2)).status)
        assertEquals(OwnScreen("mine", TestLayouts.named("mine", "Two", 2)), prefs.ownLayout.wanted())
        call("DELETE", "/mine")
        assertNull(prefs.ownLayout.wanted())
        assertEquals("mine", prefs.ownLayout.pickedId)
        call("PUT", "/mine", TestLayouts.named("mine", "Three", 3))
        assertEquals(OwnScreen("mine", TestLayouts.named("mine", "Three", 3)), prefs.ownLayout.wanted())
        // Another layout's changes leave it alone.
        call("PUT", "/other", TestLayouts.named("other"))
        assertEquals("mine", prefs.ownLayout.wanted()?.id)
    }
}
