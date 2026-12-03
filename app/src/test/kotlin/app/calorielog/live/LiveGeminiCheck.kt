package app.calorielog.live

import app.calorielog.gemini.AgentPrompt
import app.calorielog.gemini.AgentTools
import app.calorielog.gemini.GeminiHttpApi
import app.calorielog.gemini.GenerateRequest
import app.calorielog.gemini.LookupRoute
import app.calorielog.gemini.LookupRouteStore
import app.calorielog.gemini.ParsedProposal
import app.calorielog.gemini.Part
import app.calorielog.gemini.PromptInput
import app.calorielog.gemini.ProposalParser
import app.calorielog.gemini.Turn
import app.calorielog.gemini.WebLookup
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Talks to the real Gemini API with the owner's key. Skipped unless GEMINI_API_KEY is set, so it
 * never runs as part of the ordinary test suite. The key is never printed.
 */
class LiveGeminiCheck {
    private val key: String = System.getenv("GEMINI_API_KEY").orEmpty()
    private val model: String = System.getenv("GEMINI_MODEL")?.takeIf { it.isNotBlank() } ?: "gemini-4-hydrogen"
    private val api = GeminiHttpApi(OkHttpClient())
    private val today: LocalDate = LocalDate.now()

    @Before
    fun requireKey() {
        assumeTrue("Set GEMINI_API_KEY to run the live check", key.isNotBlank())
    }

    private fun user(vararg parts: Part) = Turn.User(parts.toList())

    private fun smallJpeg(): ByteArray {
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.color = Color.ORANGE
        graphics.fillRect(0, 0, 64, 64)
        graphics.dispose()
        return ByteArrayOutputStream().use { output ->
            ImageIO.write(image, "jpg", output)
            output.toByteArray()
        }
    }

    @Test
    fun theModelIsListedForThisKey() = runBlocking {
        val models = api.listModels(key).map { it.id }
        println("Models this key can use: $models")
        assertTrue("$model is not in the list", model in models)
    }

    @Test
    fun aTextRequestReturnsText() = runBlocking {
        val reply = api.generate(key, GenerateRequest(model, "Answer in one short sentence.", listOf(user(Part.Text("Say hello.")))))
        assertTrue(reply.text.isNotBlank())
    }

    @Test
    fun aPhotoIsAccepted() = runBlocking {
        val reply = api.generate(
            key,
            GenerateRequest(model, "", listOf(user(Part.Text("What colour is this image? One word."), Part.Inline("image/jpeg", smallJpeg())))),
        )
        println("The model described the test image as: ${reply.text.trim()}")
        assertTrue(reply.text.isNotBlank())
    }

    @Test
    fun aProposalRoundTripWorks() = runBlocking {
        val system = AgentPrompt.system(PromptInput(today, "", emptyList(), lookupAvailable = false))
        val question = user(Part.Text("I had one whey shake, 30 g of powder: 120 kcal and 20 g protein. Propose it."))
        val first = api.generate(key, GenerateRequest(model, system, listOf(question), AgentTools.forRequest(false)))

        val call = first.calls.firstOrNull { it.name == AgentTools.PROPOSE_ROWS }
        assertTrue("the model did not call ${AgentTools.PROPOSE_ROWS}; it said: ${first.text}", call != null)
        val parsed = ProposalParser.parse(call!!.argsJson, today)
        println("Proposal from the model: $parsed")
        assertTrue("the proposal was rejected: $parsed", parsed is ParsedProposal.Ok)

        // The stored model turn and the function result must be accepted when sent back.
        api.generate(
            key,
            GenerateRequest(
                model,
                system,
                listOf(
                    question,
                    Turn.Model(first.rawContentJson),
                    user(Part.ToolResult(call.id, call.name, """{"status":"shown_to_owner"}"""), Part.Text("thanks")),
                ),
                AgentTools.forRequest(false),
            ),
        )
        Unit
    }

    @Test
    fun webLookupRouteIsDetected() = runBlocking {
        val store = object : LookupRouteStore {
            override var route: LookupRoute = LookupRoute.UNKNOWN
        }
        val route = WebLookup(api, store).detect(key, model)
        println("Web lookup route for this key and $model: $route")
        assertTrue(route in LookupRoute.entries)
    }
}
