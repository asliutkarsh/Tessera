package dev.tessera.app

import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** An AI that draws every widget of a set at once, with [draw] for a widget such as "clock". */
class SetPainter(private val draw: ((String) -> String)? = null) : Interceptor {
    /** The requests, in the order in which they came. */
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var style = "Dusk"

    /** The widget that it does not want to draw. */
    @Volatile var refused: String? = null

    /** The widget that it takes its time for. */
    @Volatile var held: String? = null
    private val gate = CountDownLatch(1)

    fun goOn() {
        held = null
        gate.countDown()
    }

    fun sheet() = """{"name":"$style","let":{"paper":"dark ? '#16232E' : '#F6E9D7'","ink":"dark ? '#F6E9D7' : '#1E3442'"},"background":"{paper}","motif":[{"type":"circle","r":9,"fill":"{ink}"}]}"""

    fun drawing(widget: String): String {
        draw?.let { return it(widget) }
        val source = when (widget) {
            "weather" -> """{"type":"weather","place":"Pune"}"""
            "battery" -> """{"type":"device"}"""
            "calendar" -> """{"type":"calendar","days":2}"""
            else -> null
        }
        return """{"name":"$style $widget","size":[170,170],${source?.let { """"data":{"x":$it},""" }.orEmpty()}"draw":[{"type":"circle","cx":85,"cy":85,"r":40,"fill":"#FFCC00"}]}"""
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val text = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
        asked += text
        val widget = WIDGETS.entries.find { "Draw only this one: ${it.key}" in text }?.value
        val answer = if (widget == null) sheet() else drawing(widget)
        val isRefused = widget != null && widget == refused
        if (widget != null && widget == held) while (!gate.await(20, TimeUnit.MILLISECONDS)) if (chain.call().isCanceled()) throw java.io.IOException("Canceled")
        val body = if (isRefused) """{"error":{"message":"Overloaded","status":"UNAVAILABLE"}}"""
        else """data: {"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(answer)}}]},"finishReason":"STOP"}]}""" + "\n\n"
        return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (isRefused) 503 else 200).message("")
            .body(body.toResponseBody("text/event-stream".toMediaType())).build()
    }

    private companion object {
        /** How each of them is described in a request. */
        val WIDGETS = mapOf("the time" to "clock", "the weather" to "weather", "how full the battery is" to "battery", "what comes next" to "calendar")
    }
}
