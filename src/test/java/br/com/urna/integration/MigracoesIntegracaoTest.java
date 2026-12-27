package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class MigracoesIntegracaoTest extends PostgresTestSupport {

    @Test
    void contextoSobeComTodasAsMigracoesAplicadas() {
        Integer aplicadas = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where success", Integer.class);
        assertTrue(aplicadas != null && aplicadas >= 8,
                "esperava ao menos 8 migracoes aplicadas, obtive " + aplicadas);
    }

    @Test
    void tabelasDeControleEDeDadosExistem() {
        List<String> esperadas = List.of(
                "carga_execucao", "carga_arquivo", "carga_checkpoint", "carga_metadado",
                "carga_rejeitado",
                "bruto_votacao_secao", "bruto_votacao_candidato_munzona",
                "bruto_votacao_partido_munzona", "bruto_detalhe_votacao_munzona",
                "bruto_detalhe_votacao_secao", "bruto_relatorio_totalizacao",
                "bruto_historico_totalizacao", "bruto_gedai_log", "bruto_correspondencia",
                "partido", "candidato", "municipio", "zona", "secao", "aptos",
                "boletim_urna", "bu_voto", "urna_log_evento", "urna_log_resumo",
                "rdv_metrica_urna", "analise_achado", "relatorio");
        List<String> existentes = jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'",
                String.class);
        for (String tabela : esperadas) {
            assertTrue(existentes.contains(tabela), "tabela ausente: " + tabela);
        }
    }

    @Test
    void visoesMaterializadasExistemEAceitamRefresh() {
        limparTabelasDeDados(); // o Postgres e compartilhado com as demais suites
        for (String visao : List.of("mv_resumo_cargo_uf", "mv_resumo_candidato_munzona",
                "mv_resumo_comparecimento", "mv_resumo_bu_cargo_uf", "mv_resumo_origem")) {
            jdbc.update("refresh materialized view " + visao);
            List<Map<String, Object>> linhas = jdbc.queryForList(
                    "select * from " + visao + " limit 1");
            assertEquals(0, linhas.size(), "visao deveria estar vazia: " + visao);
        }
    }
}
