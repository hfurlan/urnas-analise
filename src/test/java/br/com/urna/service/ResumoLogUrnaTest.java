package br.com.urna.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class ResumoLogUrnaTest {

    private static final LocalDate VOTACAO = LocalDate.of(2026, 10, 4);

    private final StringBuilder log = new StringBuilder();

    private ResumoLogUrnaTest em(String hora, String... mensagens) {
        for (String m : mensagens) {
            linha("04/10/2026 " + hora, "INFO", "VOTA", m);
        }
        return this;
    }

    private void linha(String dataHora, String nivel, String app, String mensagem) {
        log.append(String.join("\t", dataHora, nivel, "02273095", app, mensagem, "B27072DFDAAE5C7B")).append("\r\n");
    }

    private ResumoLogUrna ler() {
        return ResumoLogUrna.ler(log.toString(), VOTACAO);
    }

    @Test
    void separaBiometriaDigitalNaoReconhecidaESemTentativa() {
        em("08:00:00", "Identificador do eleitor digitado pelo mesário", "Solicita digital. Tentativa [1] de [4]",
                "Tipo de habilitação do eleitor [biométrica]", "Eleitor foi habilitado");
        em("08:01:00", "O voto do eleitor foi computado");
        em("08:16:00", "Identificador do eleitor digitado pelo mesário", "Solicita digital. Tentativa [1] de [4]",
                "Solicita digital. Tentativa [2] de [4]", "Dado digitado não confere", "Dado digitado confere",
                "Mesário 012345678901 habilitou o eleitor", "Eleitor foi habilitado");
        em("08:16:20", "O voto do eleitor foi computado");
        em("08:20:00", "Identificador do eleitor digitado pelo mesário",
                "Ano de nascimento digitado é igual ao do cadastro", "Eleitor foi habilitado");
        em("08:20:40", "O voto do eleitor foi computado");

        ResumoLogUrna r = ler();

        assertEquals(3, r.habilitados());
        assertEquals(1, r.porBiometria());
        assertEquals(1, r.digitalNaoReconhecida());
        assertEquals(1, r.semTentarDigital());
        assertEquals(1, r.liberadosMesario());
        assertEquals(3, r.votos());
        assertEquals(3, r.tentativasDigital());
        assertEquals(1, r.dadoNaoConfere());
        assertEquals(2, r.maiorSequenciaSemBiometria());
        assertEquals(20, r.duracaoMinima());
        assertEquals(40, r.duracaoMediana());
        assertEquals(LocalDateTime.of(2026, 10, 4, 8, 1), r.primeiroVoto());
        assertArrayEquals(new int[] {32, 33}, r.limitesFaixas());
        assertEquals(2, r.semBiometriaPorFaixa()[33]);
        assertEquals("02273095", r.serial());
    }

    /** Caso real de MG: bloco binario no meio do log e um TAB trocado por outro caractere. */
    @Test
    void aproveitaOuContaLinhaDanificada() {
        em("16:50:00", "Identificador do eleitor digitado pelo mesário", "Solicita digital. Tentativa [1] de [4]");
        linha("04/10/2026 16:50:01", "INFO", "VOTA", "Número de tentativas. T\u0001\u0000\u0004");
        log.append("04/10/2026 16:50:02)INFO\t02273095\tVOTA\tTipo de habilitação do eleitor [biométrica]\tDA99\r\n");
        log.append("04/10/2026 16:50:03\tINFO)02273095\tVOTA\tEleitor 012345678901 com texto deslocado\tDA99\r\n");
        em("16:50:04", "Eleitor foi habilitado", "O voto do eleitor foi computado");

        ResumoLogUrna r = ler();

        assertEquals(1, r.porBiometria());
        assertEquals(1, r.votos());
        assertEquals("02273095", r.serial());
        assertEquals(2, r.contagem().get(ResumoLogUrna.LINHA_DANIFICADA));
        assertFalse(r.contagem().keySet().stream().anyMatch(t -> t.toString().matches(".*[\\d\\p{Cntrl}].*")));
    }

    @Test
    void ignoraEventosDeOutroTurno() {
        linha("25/10/2026 09:00:00", "INFO", "VOTA", "O voto do eleitor foi computado");

        ResumoLogUrna r = ler();

        assertEquals(0, r.votos());
        assertNull(r.primeiroVoto());
        assertNull(r.limitesFaixas());
    }

    @Test
    void nuncaGuardaIdentificadores() {
        em("08:00:00", "Mesário 012345678901 registrado", "Título digitado para encerramento: 0123456789");
        linha("04/10/2026 08:00:00", "ALERTA", "VOTA", "Título 012345678901 é válido para suspender a votação");
        linha("04/10/2026 08:00:00", "ERRO", "GAP", "Mídia 6F4108493CC3D22AB9B7 com defeito");

        ResumoLogUrna r = ler();

        assertFalse(r.contagem().keySet().toString().matches(".*\\d{2}.*"), r.contagem().toString());
        assertEquals("Mídia X com defeito", ResumoLogUrna.semIdentificadores("Mídia 6F4108493CC3D22AB9B7 com defeito"));
        assertEquals(2, r.eventos().size()); // so o alerta e o erro
    }

    @Test
    void datasDeVotacaoSaoOPrimeiroEOUltimoDomingoDeOutubro() {
        assertEquals(VOTACAO, LogUrnaService.dataVotacao(2026, 1));
        assertEquals(LocalDate.of(2026, 10, 25), LogUrnaService.dataVotacao(2026, 2));
        assertEquals(LocalDate.of(2022, 10, 30), LogUrnaService.dataVotacao(2022, 2));
    }
}
