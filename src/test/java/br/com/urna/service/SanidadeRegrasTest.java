package br.com.urna.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SanidadeRegrasTest {

    @Test
    void comparecimentoExcedeAptosSomenteQuandoMaior() {
        assertTrue(SanidadeRegras.comparecimentoExcedeAptos(100, 101));
        assertFalse(SanidadeRegras.comparecimentoExcedeAptos(100, 100));
        assertFalse(SanidadeRegras.comparecimentoExcedeAptos(null, 101));
        assertFalse(SanidadeRegras.comparecimentoExcedeAptos(100, null));
    }

    @Test
    void votosExcedemAptosSomenteQuandoMaior() {
        assertTrue(SanidadeRegras.votosExcedemAptos(51, 50));
        assertFalse(SanidadeRegras.votosExcedemAptos(50, 51));
        assertFalse(SanidadeRegras.votosExcedemAptos(50, 50));
        assertFalse(SanidadeRegras.votosExcedemAptos(null, 10));
    }

    @Test
    void somaDivergenteQuandoDiferente() {
        assertTrue(SanidadeRegras.somaDivergente(10, 9));
        assertFalse(SanidadeRegras.somaDivergente(10, 10));
    }

    @Test
    void severidadeCresceComCriticidade() {
        assertEquals("ALTA", SanidadeRegras.severidadePara("comparecimento-maior-aptos"));
        assertEquals("MEDIA", SanidadeRegras.severidadePara("bu-ausente"));
        assertEquals("INFO", SanidadeRegras.severidadePara("ranking-desvio-participacao"));
    }
}
