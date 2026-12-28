package br.com.urna.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import br.com.urna.domain.Camada;
import br.com.urna.domain.TipoRecurso;
import org.junit.jupiter.api.Test;

class ResourceClassifierTest {

    private static final String DATASET_RESULTADOS = "resultados-2026";
    private static final String DATASET_BU = "resultados-2026-boletim-de-urna";

    @Test
    void classificaVotacaoSecaoPorUf() {
        TipoRecurso tipo = ResourceClassifier.classificar(DATASET_RESULTADOS,
                "MG - Votação por seção eleitoral - 2026",
                "https://cdn.tse.jus.br/estatistica/sead/odsele/votacao_secao/votacao_secao_2026_MG.zip");
        assertEquals(Camada.CSV, tipo.camada());
        assertEquals("votacao_secao", tipo.tipo());
        assertEquals("MG", tipo.uf());
    }

    @Test
    void classificaVotacaoSecaoBr() {
        TipoRecurso tipo = ResourceClassifier.classificar(DATASET_RESULTADOS,
                "Presidente - Votação por seção eleitoral - 2026",
                "https://cdn.tse.jus.br/estatistica/sead/odsele/votacao_secao/votacao_secao_2026_BR.zip");
        assertEquals(Camada.CSV, tipo.camada());
        assertEquals("BR", tipo.uf());
    }

    @Test
    void classificaMunzonaCandidato() {
        TipoRecurso tipo = ResourceClassifier.classificar(DATASET_RESULTADOS,
                "Votação nominal por município e zona",
                "https://cdn.tse.jus.br/estatistica/sead/odsele/votacao_candidato_munzona/"
                        + "votacao_candidato_munzona_2026.zip");
        assertEquals(Camada.CSV, tipo.camada());
        assertEquals("votacao_candidato_munzona", tipo.tipo());
        assertNull(tipo.uf());
    }

    @Test
    void classificaDetalhesERelatorios() {
        assertEquals("detalhe_votacao_secao", ResourceClassifier.classificar(DATASET_RESULTADOS, "",
                "https://cdn.tse.jus.br/estatistica/sead/odsele/detalhe_votacao_secao/"
                        + "detalhe_votacao_secao_2026.zip").tipo());
        assertEquals("detalhe_votacao_munzona", ResourceClassifier.classificar(DATASET_RESULTADOS, "",
                "https://cdn.tse.jus.br/estatistica/sead/odsele/detalhe_votacao_munzona/"
                        + "detalhe_votacao_munzona_2026.zip").tipo());
        assertEquals("outro", ResourceClassifier.classificar(DATASET_RESULTADOS,
                "MG - Relatório Resultado Totalização - 2026",
                "https://cdn.tse.jus.br/estatistica/sead/odsele/relatorio_resultado_totalizacao/"
                        + "Relatorio_Resultado_Totalizacao_2026_MG.zip").tipo());
        assertEquals("outro", ResourceClassifier.classificar(DATASET_RESULTADOS, "",
                "https://cdn.tse.jus.br/estatistica/sead/eleicoes/eleicoes2026/"
                        + "historicototalizacao/Historico_Totalizacao_Presidente_BR_1T_2026.zip").tipo());
    }

    @Test
    void classificaBwebComTurnoEUf() {
        TipoRecurso tipo = ResourceClassifier.classificar(DATASET_BU,
                "MG - Boletim de Urna - Segundo turno - 26.10.2026",
                "https://cdn.tse.jus.br/estatistica/sead/eleicoes/eleicoes2026/buweb/"
                        + "bweb_2t_MG_261020260742.zip");
        assertEquals(Camada.BU, tipo.camada());
        assertEquals("bweb", tipo.tipo());
        assertEquals("MG", tipo.uf());
        assertEquals(Integer.valueOf(2), tipo.turno());
    }

    @Test
    void extraiUfETurnoDoPacoteTransmitidoReal() {
        TipoRecurso tipo = ResourceClassifier.classificar(
                "resultados-2026-arquivos-transmitidos-para-totalizacao",
                "AC - Arquivos transmitidos para totalização - Segundo turno",
                "https://cdn.tse.jus.br/estatistica/sead/eleicoes/eleicoes2026/arqurnatot/"
                        + "bu_imgbu_logjez_rdv_vscmr_2026_2t_AC.zip");
        assertEquals(Camada.TRANSMITIDOS, tipo.camada());
        assertEquals("AC", tipo.uf());
        assertEquals(2, tipo.turno());
    }

    @Test
    void classificaTransmitidosGedaiCorrespondenciasPorDataset() {
        assertEquals(Camada.TRANSMITIDOS, ResourceClassifier.classificar(
                "resultados-2026-arquivos-transmitidos-para-totalizacao",
                "Resultados 2026 - Arquivos transmitidos", "https://cdn.tse.jus.br/qualquer/coisa.zip")
                .camada());
        assertEquals("outro", ResourceClassifier.classificar(
                "resultados-2026-logs-do-sistema-de-preparacao-das-urnas-eletronicas-gedai",
                "Logs Gedai 1º turno", "https://cdn.tse.jus.br/qualquer/gedai.zip").tipo());
        assertEquals(Camada.CORRESPONDENCIA, ResourceClassifier.classificar(
                "resultados-2026-correspondencias-esperadas-e-efetivadas-1o-turno",
                "Correspondências 1º turno", "https://cdn.tse.jus.br/qualquer/corr.zip").camada());
    }
}
