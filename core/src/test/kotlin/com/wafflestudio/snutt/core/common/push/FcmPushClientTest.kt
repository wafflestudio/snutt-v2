package com.wafflestudio.snutt.core.common.push

import com.google.api.client.json.gson.GsonFactory
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.Message
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.security.KeyPairGenerator
import java.util.Base64

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FcmPushClientTest {
    private val client = FcmPushClient(fakeServiceAccountJson(), "com.example.snutt")

    @AfterAll
    fun tearDown() {
        FirebaseApp.getInstance().delete()
    }

    @Test
    fun `FCM data에 push_id를 싣고 관리자 data의 push_id보다 우선한다`() {
        val message =
            TargetedPushMessage(
                fcmRegistrationId = "token",
                message =
                    PushMessage(
                        title = "제목",
                        body = "본문",
                        urlScheme = "snutt://notifications",
                        data = mapOf("key" to "value", "push_id" to "admin-supplied"),
                    ),
                pushId = "diary-20261014-190000-k3x9ab",
            )

        val data = with(client) { message.toFcmMessage() }.data()

        assertThat(data).containsAllEntriesOf(
            mapOf(
                "push_id" to "diary-20261014-190000-k3x9ab",
                "key" to "value",
                "url_scheme" to "snutt://notifications",
            ),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun Message.data(): Map<String, String> {
        val json = GsonFactory.getDefaultInstance()
        return json.fromString(json.toString(this), Map::class.java)["data"] as Map<String, String>
    }

    private fun fakeServiceAccountJson(): String {
        val privateKey =
            KeyPairGenerator
                .getInstance("RSA")
                .apply { initialize(2048) }
                .generateKeyPair()
                .private
        val pem =
            "-----BEGIN PRIVATE KEY-----\\n" +
                Base64.getEncoder().encodeToString(privateKey.encoded) +
                "\\n-----END PRIVATE KEY-----\\n"
        return """
            {
              "type": "service_account",
              "project_id": "test-project",
              "private_key_id": "test-key-id",
              "private_key": "$pem",
              "client_email": "test@test-project.iam.gserviceaccount.com",
              "client_id": "1",
              "token_uri": "https://oauth2.googleapis.com/token"
            }
            """.trimIndent()
    }
}
