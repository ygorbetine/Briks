package app.briks.mobile.ui

import org.junit.Assert.*
import org.junit.Test

class SearchTest {
    @Test fun semAcentoEMaiuscula() {
        assertTrue(Search.matches("joao", "João Victor Courty", "jvcourty"))
        assertTrue(Search.matches("JOÃO", "Joao Victor", ""))
        assertTrue(Search.matches("cafe", "Café da Manhã"))
        assertFalse(Search.matches("maria", "João Victor", "jvcourty"))
    }
    @Test fun vazioCasaComTudo() { assertTrue(Search.matches("", "qualquer")); assertTrue(Search.matches("   ", "x")) }
    @Test fun nickComArroba() { assertTrue(Search.matches("@jvc", "João", "jvcourty")); assertTrue(Search.matches("jvc", "João", "jvcourty")) }
    @Test fun variosTermos() { assertTrue(Search.matches("victor cou", "João Victor Courty")); assertFalse(Search.matches("victor zzz", "João Victor Courty")) }
    @Test fun parteDoNome() { assertTrue(Search.matches("vin", "Vinicius Soares", "vinicin")); assertFalse(Search.matches("vic", "Rafael", "faustini")) }
}
