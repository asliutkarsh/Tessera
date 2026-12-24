package dev.tessera.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class ExpressionTest {
    private val format = FormatContext(Locale.US, ZoneId.of("UTC"), 1_700_000_000_000L)
    private val data = Json.parseToJsonElement(
        """{"x":10,"x-1":77,"y":"4","zero":0,"name":"Ada","status":"operational","yes":true,"no":false,"yesText":"true","blank":"","null":null,
           "huge":1e999999999,"tiny":1e-999999999,"day":"2023-11-14","list":[1,2,3],"pair":[10,20],
           "own":[{"units":2,"nav":"10.5"},{"units":3,"nav":20}],
           "holes":[{"units":2},{"nav":20}],
           "parts":[{"s":"up"},{"s":"down"},{"s":"up"},{}]}""",
    )
    private val scope = Scope(mapOf("a" to SourceSnapshot(data, format.now)), "a", failed = setOf("b"))

    private fun value(expression: String) = BoundText.parse("{{ $expression }}").render(scope, format)
    private fun problem(expression: String) =
        assertThrows(expression, BindingSyntaxException::class.java) { Expression.parse(expression) }.message!!

    private fun check(vararg cases: Pair<String, String>) = cases.forEach { (expression, expected) ->
        assertEquals(expression, expected, value(expression))
    }

    @Test fun `operators bind as in arithmetic and go from left to right`() = check(
        "2 + 3 * 4" to "14",
        "(2 + 3) * 4" to "20",
        "10 - 4 - 3" to "3",
        "100 / 10 / 5" to "2",
        "7 % 4 * 2" to "6",
        "-2 * -3" to "6",
        "0.1 + 0.2" to "0.3",
        "1 + 1 == 2 && 3 > 2" to "true",
        "true || false && false" to "true",
        "(true || false) && false" to "false",
        "!true || true" to "true",
        "1 < 2 == true" to "true",
        "1 == 2 ? 'a' : 1 == 1 ? 'b' : 'c'" to "b",
        "1 == 1 ? 2 == 3 ? 'a' : 'b' : 'c'" to "b",
    )

    @Test fun `a long result is shortened where it is shown but not where it is used`() = check(
        "10 / 3" to "3.333333",
        "1 / 30000" to "0.0000333333",
        "'a ' + 10 / 3" to "a 3.333333",
        "10 / 3 * 3000000" to "10000000",
        "10 / 3 | number:8" to "3.33333333",
    )

    @Test fun `a path ends where the name does`() = check(
        "\$a.x - 1" to "9",
        "\$a.x -1" to "9",
        "\$a.x-1" to "77",
        "\$a['x']-1" to "9",
        "\$a.x*2" to "20",
        "\$a.list[*]*2" to "2, 4, 6",
        "\$a.list[*] * 2 | sum" to "12",
        "\$a.list.* * 2 | sum" to "12",
        "\$a.list[1:]*\$a.pair" to "20, 60",
        "\$.x/\$a.y" to "2.5",
        "\$a.x>5?'more':'less'" to "more",
    )

    @Test fun `a filter applies to everything on its left, or to what is in the brackets`() = check(
        "\$a.x + 1 | number:2" to "11.00",
        "(\$a.x / 3 | number:1) + ' kg'" to "3.3 kg",
        "(\$a.list | count) > 2 ? 'many' : 'few' | upper" to "MANY",
        "(\$a.nope | default:0) + 1" to "1",
        "(\$a.day | date:d MMM (EEE)) + '.'" to "14 Nov (Tue).",
        "(\$a.nope | default:'a) b') + '.'" to "a) b.",
        "\$a.nope | default::)" to ":)",
        "\$a.nope | default:" to "",
    )

    @Test fun `text is joined and compared as text`() = check(
        "'NAV ' + \$a.y" to "NAV 4",
        "\$a.x + ' of ' + 20" to "10 of 20",
        "\$a.status == 'operational' ? 'Up' : \"Down\"" to "Up",
        "\$a.day >= '2023-11-01'" to "true",
        "'a | b }} c'" to "a | b }} c",
        "\$a.y == 4.0" to "true",
        "\$a.yesText == true" to "true",
        "\$a.name == 1" to "false",
        "\$a.name != 1" to "true",
    )

    @Test fun `missing data stays missing until default fills it in`() = check(
        "\$a.nope + 1" to "—",
        "'NAV ' + \$a.null" to "—",
        "\$a.x / \$a.zero" to "—",
        "\$a.x % 0" to "—",
        "\$a.name * 2" to "—",
        "\$a.name < 3" to "—",
        "-\$a.nope" to "—",
        "!\$a.nope" to "—",
        "\$a.nope == 'x'" to "—",
        "\$a.nope > 1 ? 'yes' : 'no'" to "—",
        "\$a.x > 1 ? \$a.nope : 'no'" to "—",
        "\$a.x > 1 ? 'yes' : \$a.nope" to "yes",
        "\$a.nope > 1 && \$a.no" to "false",
        "\$a.nope > 1 || \$a.yes" to "true",
        "\$a.nope > 1 || \$a.no" to "—",
        "\$a.x / 0 | default:none" to "none",
    )

    @Test fun `conditions read what an API sends for yes and no`() = check(
        "\$a.yesText ? 1 : 2" to "1",
        "\$a.zero ? 1 : 2" to "2",
        "\$a.blank ? 1 : 2" to "2",
        "\$a.name ? 1 : 2" to "1",
        "\$b@failed ? 1 : 2" to "1",
        "\$a@failed" to "false",
    )

    @Test fun `lists are calculated item by item`() = check(
        "\$a.own[*].units * \$a.own[*].nav | sum" to "81",
        "\$a.own[*].units * \$a.own[*].nav | sum | currency:USD" to "$81.00",
        "\$a.list * 10" to "10, 20, 30",
        "10 - \$a.list" to "9, 8, 7",
        "\$a.list + \$a.pair" to "—",
        "\$a.parts[*].s == 'up' ? 1 : 0 | sum" to "2",
        "\$a.list > 1 ? \$a.list : 0" to "0, 2, 3",
    )

    @Test fun `a total is missing when an item could not be calculated`() = check(
        // Leaving out the gaps would pair the units of one row with the price of another.
        "\$a.holes[*].units * \$a.holes[*].nav | sum" to "—",
        "\$a.own[*].units / (\$a.own[*].units - 2) | sum" to "—",
        "\$a.holes[*].units | sum" to "2",
    )

    @Test(timeout = 5_000) fun `extreme numbers are missing instead of slow`() {
        check(
            "\$a.huge" to "1e999999999",
            "\$a.huge | number" to "—",
            "\$a.huge * 1" to "—",
            "\$a.huge | sum" to "—",
            "\$a.huge | date:HH:mm" to "—",
            "\$a.huge == 1" to "false",
            "\$a.tiny + 1" to "1",
            "1e60 * 1e60" to "—",
            "1e99 % 7 >= 0" to "true",
            "99999999999999999 | ago" to "—",
        )
        assertTrue("too large" in problem("1e999999999"))
        assertTrue("needs a number" in problem("\$a.x | mul:1e999999999"))
        // Without rounding, each step would double the number of digits.
        assertEquals("1.0000000005", value((1..5_000).joinToString(" * ") { "1.0000000000001" } + " | number:10"))
    }

    @Test(timeout = 5_000) fun `a hostile template cannot use up the stack`() {
        val levels = 20_000
        listOf("(".repeat(levels) + "1" + ")".repeat(levels), "-".repeat(levels) + "1", "!".repeat(levels) + "1", "1 ? ".repeat(levels), "1 ? 2 : ".repeat(levels) + "3")
            .forEach { assertEquals("This expression has too many levels", problem(it)) }
        assertEquals("20001", value("1" + " + 1".repeat(levels)))
        assertEquals("last", value((1..40).joinToString("") { "\$a.x == ${it + 10} ? 'n$it' : " } + "'last'"))
    }

    @Test fun `mistakes are explained`() {
        fun assertSays(expression: String, words: String) =
            assertTrue("$expression: ${problem(expression)}", words in problem(expression))
        assertSays("price", "must start with \$source")
        assertSays("\$a.x == up", "Put a text in quotes")
        assertSays("\$a.x = 1", "Use == to compare")
        assertSays("\$a.x > 1 & \$a.y > 1", "Use &&")
        assertSays("\$a.x +", "A value is missing at the end")
        assertSays("(\$a.x + 1", "Missing ')'")
        assertSays("\$a.x + 1)", "')' too many")
        assertSays("\$a.name == 'Ada", "Missing '")
        assertSays("\$a.x > 1 ? 'yes'", "needs both values")
        assertSays("\$a.x > 1 ? \$a.x | number : 0", "Put brackets around a value with a filter")
        assertSays("\$a.list | count > 2", "Put brackets around a value with filters")
        assertSays("\$a.x : 1", "without a '?'")
        assertSays("\$a.x \$a.y", "Unexpected \"\$a.y\"")
        assertSays("\$a@changed", "@updated or @failed")
        assertSays("\$a.x |", "no filter after '|'")
        assertSays("\$a.x || | upper", "Unexpected")
        assertSays("secret.token", "Keys work only in the url and headers")
    }
}
