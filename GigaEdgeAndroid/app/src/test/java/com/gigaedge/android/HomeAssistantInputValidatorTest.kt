package com.gigaedge.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantInputValidatorTest {

    private fun token(
        header: String = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9",
        payload: String = "eyJzdWIiOiJhYmNkZWZnaGlqa2xtbm9wcXJzdHV2d3h5eiJ9",
        signature: String = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ",
    ): String = "$header.$payload.$signature"

    @Test
    fun acceptsValidHomeAssistantUrls() {
        assertNull(HomeAssistantInputValidator.validateUrl("https://ha.example.com/api/mcp/assist"))
        assertNull(HomeAssistantInputValidator.validateUrl("  https://homeassistant.local:8123/api/mcp/assist  "))
        assertNull(HomeAssistantInputValidator.validateUrl("http://192.168.1.50:8124/api/mcp/assist"))
        assertNull(HomeAssistantInputValidator.validateUrl("HTTPS://HA.EXAMPLE.COM/api/mcp/assist"))
        assertTrue(HomeAssistantInputValidator.isValidUrl("https://ha.example.com/api/mcp/assist"))
        assertTrue(HomeAssistantSettings.isHttpUrl("https://ha.example.com/api/mcp/assist"))
    }

    @Test
    fun rejectsEmptyAndMalformedUrls() {
        assertEquals(HomeAssistantInputError.URL_EMPTY, HomeAssistantInputValidator.validateUrl("   "))
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("ftp://ha.example.com/api/mcp/assist"),
        )
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("ha.example.com/api/mcp/assist"),
        )
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("https:///api/mcp/assist"),
        )
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("https://ha.example.com"),
        )
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("https://ha.example.com/api/mcp/assist with space"),
        )
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("https://ha.example.com/api/mcp/assist\n?x=1"),
        )
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("https://user:pass@ha.example.com/api/mcp/assist"),
        )
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("https://ha.example.com/api/mcp/assist#frag"),
        )
        assertEquals(
            HomeAssistantInputError.URL_INVALID,
            HomeAssistantInputValidator.validateUrl("https://ha.example.com:99999/api/mcp/assist"),
        )
        assertEquals(
            HomeAssistantInputError.URL_TOO_LONG,
            HomeAssistantInputValidator.validateUrl(
                "https://ha.example.com/" + "a".repeat(HomeAssistantInputValidator.MAX_URL_LENGTH)
            ),
        )
        assertFalse(HomeAssistantSettings.isHttpUrl("https://user:pass@ha.example.com/api/mcp/assist"))
    }

    @Test
    fun acceptsJwtLikeLongLivedToken() {
        assertNull(HomeAssistantInputValidator.validateToken(token()))
        assertNull(HomeAssistantInputValidator.validateToken("  ${token()}  "))
        assertTrue(HomeAssistantInputValidator.isValidToken(token()))
    }

    @Test
    fun rejectsMalformedTokensWithoutEchoingSecret() {
        assertEquals(
            HomeAssistantInputError.TOKEN_FORMAT,
            HomeAssistantInputValidator.validateToken(""),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_FORMAT,
            HomeAssistantInputValidator.validateToken("short-token"),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_FORMAT,
            HomeAssistantInputValidator.validateToken("not.a.jwt"),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_FORMAT,
            HomeAssistantInputValidator.validateToken(token(header = "abc.def.ghi.extra")),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_FORMAT,
            HomeAssistantInputValidator.validateToken(token(header = "abc", payload = "defg", signature = "hijklmnop")),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_FORMAT,
            HomeAssistantInputValidator.validateToken(token(signature = "abc def")),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_FORMAT,
            HomeAssistantInputValidator.validateToken(token().replace(".", ".\n")),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_FORMAT,
            HomeAssistantInputValidator.validateToken(token(signature = "abc_def!")),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_BEARER_PREFIX,
            HomeAssistantInputValidator.validateToken("Bearer ${token()}"),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_BEARER_PREFIX,
            HomeAssistantInputValidator.validateToken("bearer ${token()}"),
        )
        assertEquals(
            HomeAssistantInputError.TOKEN_TOO_LONG,
            HomeAssistantInputValidator.validateToken(
                token() + "a".repeat(HomeAssistantInputValidator.MAX_TOKEN_LENGTH)
            ),
        )
    }
}
