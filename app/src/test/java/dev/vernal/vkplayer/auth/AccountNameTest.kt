package dev.vernal.vkplayer.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountNameTest {
	@Test fun removesOnlyTheVerificationSuffixFromCachedNames() {
		assertEquals("Иван Иванов", cleanAccountName("Иван ИвановПодтверждённый аккаунт"))
		assertEquals("Иван Иванов", cleanAccountName("Иван Иванов Подтвержденный аккаунт | ВКонтакте"))
		assertEquals("Иван Иванов", cleanAccountName("  Иван Иванов | ВКонтакте"))
		assertEquals("Иван Подтвержденный", cleanAccountName("Иван Подтвержденный"))
	}
}
