package co.abaye.mailtice

import co.abaye.mailtice.provider.ProviderException
import co.abaye.mailtice.provider.errorSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The log keeps the first line of an error, so the reason has to be on it. */
class ProviderErrorTest {
    @Test
    fun googleErrorsKeepTheirReason() {
        val body = """
            {
              "error": {
                "code": 403,
                "message": "User-rate limit exceeded.  Retry after 2026-11-20T10:53:00.000Z",
                "errors": [
                  {
                    "message": "User-rate limit exceeded.",
                    "domain": "usageLimits",
                    "reason": "rateLimitExceeded"
                  }
                ],
                "status": "PERMISSION_DENIED"
              }
            }
        """.trimIndent()
        val e = ProviderException.of(403, body)
        assertIs<ProviderException.Transient>(e)
        assertEquals("HTTP 403 rateLimitExceeded: User-rate limit exceeded. Retry after 2026-11-20T10:53:00.000Z", e.message)
    }

    @Test
    fun otherShapesAreOneLineToo() {
        // Google without an errors list, Microsoft Graph, and an OAuth token endpoint.
        assertEquals(
            "UNAUTHENTICATED: Invalid credentials",
            errorSummary("""{"error": {"status": "UNAUTHENTICATED", "message": "Invalid credentials"}}"""),
        )
        assertEquals(
            "ErrorAccessDenied: Access is denied.",
            errorSummary("""{"error": {"code": "ErrorAccessDenied", "message": "Access is denied."}}"""),
        )
        assertEquals(
            "invalid_grant: Token has been expired or revoked.",
            errorSummary("""{"error": "invalid_grant", "error_description": "Token has been expired or revoked."}"""),
        )
    }

    @Test
    fun aBodyThatIsNotErrorJsonIsFoldedOntoOneLine() {
        assertEquals("<html> <body>Blocked</body> </html>", errorSummary("<html>\n  <body>Blocked</body>\n</html>"))
        assertEquals("HTTP 502", ProviderException.of(502, "").message)
    }
}
