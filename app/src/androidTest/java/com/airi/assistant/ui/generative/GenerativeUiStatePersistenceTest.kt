package com.airi.assistant.ui.generative

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiStatePersistenceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun processRecreationRestoresOnlyAllowlistedChecklistAndSelectionState() {
        context.getSharedPreferences("genui_safe_state_v1", Context.MODE_PRIVATE).edit().clear().commit()
        val key = GenerativeUiStateStore.key("message-42", "block-a", schemaVersion = 3)
        val first = GenerativeUiStateStore(context)
        first.update(key) {
            it.copy(
                selectedIndex = 2,
                checkedItems = mapOf("safe-item" to true),
                formValues = mapOf("password" to "SENTINEL_PRIVATE_VALUE"),
                submitted = true,
                ratingValues = mapOf("rating" to 5),
            )
        }

        val afterProcessRecreation = GenerativeUiStateStore(context).state(key)
        assertEquals(2, afterProcessRecreation.selectedIndex)
        assertEquals(true, afterProcessRecreation.checkedItems["safe-item"])
        assertTrue(afterProcessRecreation.formValues.isEmpty())
        assertTrue(afterProcessRecreation.ratingValues.isEmpty())
        val persisted = context.getSharedPreferences("genui_safe_state_v1", Context.MODE_PRIVATE).all.toString()
        assertTrue(!persisted.contains("SENTINEL_PRIVATE_VALUE"))
    }

    @Test
    fun schemaVersionsAndMessageDeletionAreIsolated() {
        context.getSharedPreferences("genui_safe_state_v1", Context.MODE_PRIVATE).edit().clear().commit()
        val oldSchemaKey = GenerativeUiStateStore.key("message-7", "same", schemaVersion = 1)
        val newSchemaKey = GenerativeUiStateStore.key("message-7", "same", schemaVersion = 2)
        GenerativeUiStateStore(context).update(oldSchemaKey) { it.copy(checkedItems = mapOf("item" to true)) }
        val store = GenerativeUiStateStore(context)
        assertTrue(store.state(newSchemaKey).checkedItems.isEmpty())
        store.removeMessage("message-7")
        assertTrue(GenerativeUiStateStore(context).state(oldSchemaKey).checkedItems.isEmpty())
    }

    @Test
    fun accountScopeNeverRestoresAnotherAccountsState() {
        context.getSharedPreferences("genui_safe_state_v1", Context.MODE_PRIVATE).edit().clear().commit()
        val key = GenerativeUiStateStore.key("message-9", "checklist", schemaVersion = 1)
        GenerativeUiStateStore(context, "account-a").update(key) { it.copy(checkedItems = mapOf("private-choice" to true)) }
        assertTrue(GenerativeUiStateStore(context, "account-b").state(key).checkedItems.isEmpty())
    }

    @Test
    fun clearingOneAccountPreservesOtherAccountsPersistedState() {
        context.getSharedPreferences("genui_safe_state_v1", Context.MODE_PRIVATE).edit().clear().commit()
        val key = GenerativeUiStateStore.key("message-10", "checklist")
        val accountA = GenerativeUiStateStore(context, "account-a")
        val accountB = GenerativeUiStateStore(context, "account-b")
        accountA.update(key) { it.copy(checkedItems = mapOf("a-choice" to true)) }
        accountB.update(key) { it.copy(checkedItems = mapOf("b-choice" to true)) }
        accountA.clear()
        assertTrue(GenerativeUiStateStore(context, "account-a").state(key).checkedItems.isEmpty())
        assertEquals(true, GenerativeUiStateStore(context, "account-b").state(key).checkedItems["b-choice"])
    }
}
