package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CatalogoRepository;
import br.com.urna.service.CsvIngestaoService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class IngestaoCsvIntegracaoTest extends PostgresTestSupport {

    @Autowired
    CsvIngestaoService ingestao;

    @Autowired
    CatalogoRepository catalogo;

    @BeforeEach
    void limpar() {
        limparTabelasDeDados();
    }

    @Test
    void ingereVotacaoSecaoComCabecalhoDinamicoEIdempotencia() throws Exception {
        StringBuilder csv = new StringBuilder();
        csv.append("DT_ELEICAO;SG_UF;CD_MUNICIPIO;NM_MUNICIPIO;NR_ZONA;NR_SECAO;NR_TURNO;")
           .append("CD_CARGO;NR_VOTAVEL;NM_VOTAVEL;NR_PARTIDO;SG_PARTIDO;QT_VOTOS\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;10;1;1;10;Candidato A;11;PP;7\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;10;1;1;15;Candidato B;15;PT;5\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;11;1;1;10;Candidato A;11;PP;9\n");

        Path zip = FixturesCarga.zipComEntradas(pastaTemporaria, "votacao_secao_2026_MG.zip",
                Map.of("votacao_secao_2026_MG.csv", FixturesCarga.csv(csv)));

        long arquivoId = FixturesCarga.inserirArquivo(catalogo, "res-csv-mg", "resultados-2026",
                "MG - Votação por seção eleitoral - 2026", zip.toUri().toString(), "csv",
                "votacao_secao", "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "res-csv-mg");

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipCsv(arquivo, entrada);
        }

        assertEquals(3L, jdbc.queryForObject(
                "select count(*) from bruto_votacao_secao where arquivo_id = ?",
                Long.class, arquivoId));
        Map<String, Object> linha = jdbc.queryForMap("""
                select uf, cd_cargo, nr_votavel, nm_votavel, qt_votos, payload
                from bruto_votacao_secao where arquivo_id = ? and nr_secao = 10 and nr_votavel = '10'
                """, arquivoId);
        assertEquals("MG", linha.get("uf"));
        assertEquals(1, ((Number) linha.get("cd_cargo")).intValue());
        assertEquals("Candidato A", linha.get("nm_votavel"));
        assertEquals(7, ((Number) linha.get("qt_votos")).intValue());
        assertNotNull(linha.get("payload"));

        Integer cabecalhos = jdbc.queryForObject(
                "select count(*) from carga_metadado where arquivo_id = ? and tipo = 'cabecalho_csv'",
                Integer.class, arquivoId);
        assertEquals(1, cabecalhos);

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipCsv(arquivo, entrada);
        }
        assertEquals(3L, jdbc.queryForObject(
                "select count(*) from bruto_votacao_secao where arquivo_id = ?",
                Long.class, arquivoId));
    }

    @Test
    void ingereDetalheSecaoComAptosEComparecimento() throws Exception {
        StringBuilder csv = new StringBuilder();
        csv.append("DT_ELEICAO;SG_UF;CD_MUNICIPIO;NM_MUNICIPIO;NR_ZONA;NR_SECAO;NR_TURNO;QT_APTOS;")
           .append("QT_COMPARECIMENTO;QT_ABSTENCOES;QT_BRANCOS;QT_NULOS\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;10;1;100;80;20;3;2\n");

        Path zip = FixturesCarga.zipComEntradas(pastaTemporaria, "detalhe_secao_2026.zip",
                Map.of("detalhe.csv", FixturesCarga.csv(csv)));

        FixturesCarga.inserirArquivo(catalogo, "res-det-mg", "resultados-2026",
                "Detalhe da apuração por seção eleitoral",
                zip.toUri().toString(), "csv", "detalhe_votacao_secao", "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "res-det-mg");

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipCsv(arquivo, entrada);
        }

        Map<String, Object> linha = jdbc.queryForMap(
                "select qt_aptos, qt_comparecimento, qt_abstencoes from bruto_detalhe_votacao_secao "
                        + "where uf = 'MG' and nr_secao = 10");
        assertEquals(100, ((Number) linha.get("qt_aptos")).intValue());
        assertEquals(80, ((Number) linha.get("qt_comparecimento")).intValue());
        assertEquals(20, ((Number) linha.get("qt_abstencoes")).intValue());
    }

    @Test
    void rejeitaTipoSemEspecificacaoSemFalhar() throws Exception {
        Path zip = FixturesCarga.zipComEntradas(pastaTemporaria, "desconhecido.zip",
                Map.of("x.csv", FixturesCarga.csv(new StringBuilder("A;B\n1;2\n"))));
        FixturesCarga.inserirArquivo(catalogo, "res-tipo-x", "resultados-2026", "desconhecido",
                zip.toUri().toString(), "csv", "tipo_inexistente", "MG", null);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "res-tipo-x");

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipCsv(arquivo, entrada);
        }
        Integer rejeitados = jdbc.queryForObject(
                "select count(*) from carga_rejeitado where motivo like 'tipo-sem-espec%'",
                Integer.class);
        assertEquals(1, rejeitados);
    }

    @Test
    void linhasComSeparadorDentroDeAspasSaoDivididasCorretamente() {
        List<String> campos = java.util.Arrays.asList(
                CsvIngestaoService.dividirLinha("2026;\"Belo; Horizonte\";10;20"));
        assertEquals(java.util.List.of("2026", "Belo; Horizonte", "10", "20"), campos);
    }
}
