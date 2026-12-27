package com.moneymanager.presenter.parts

import com.moneymanager.credentialvault.VaultState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CredentialsPromptTest {
    @Test
    fun the_question_depends_on_whether_there_is_a_file() {
        assertNull(credentialsQuestion(null, VaultState.Locked("/a")))
        assertNull(credentialsQuestion("Download", VaultState.Unbound))
        assertEquals(CredentialsQuestion.Unlock("Download", "/a"), credentialsQuestion("Download", VaultState.Locked("/a")))
        assertEquals(CredentialsQuestion.Create("Download", "/a"), credentialsQuestion("Download", VaultState.NoFile("/a")))
    }

    @Test
    fun a_new_password_has_to_be_typed_twice() {
        val create = CredentialsQuestion.Create("Download", "/a")
        assertFalse(canAnswer(create, "/a", "secret", "secre"))
        assertTrue(canAnswer(create, "/a", "secret", "secret"))
        assertFalse(canAnswer(create, " ", "secret", "secret"))
        assertFalse(canAnswer(create, "/a", "", ""))
        assertTrue(canAnswer(CredentialsQuestion.Unlock("Download", "/a"), "/a", "secret", ""))
    }
}
