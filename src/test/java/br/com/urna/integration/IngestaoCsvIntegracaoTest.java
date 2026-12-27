package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CatalogoRepository;
import br.com.urna.service.CsvIngestaoService;
import java.nio.charset.StandardCharsets;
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
           .append("CD_CARGO;NR_VOTAVEL;NM_VOTAVEL;NR_PARTIDO;SG_PARTIDO;QT_VOTOS;SQ_CANDIDATO\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;10;1;1;10;Candidato A;11;PP;7;130001\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;10;1;1;15;Candidato B;15;PT;5;-1\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;11;1;1;10;Candidato A;11;PP;9;130001\n");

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
                select uf, cd_cargo, nr_votavel, nm_votavel, qt_votos, sq_candidato
                from bruto_votacao_secao where arquivo_id = ? and nr_secao = 10 and nr_votavel = '10'
                """, arquivoId);
        assertEquals("MG", linha.get("uf"));
        assertEquals(1, ((Number) linha.get("cd_cargo")).intValue());
        assertEquals("Candidato A", linha.get("nm_votavel"));
        assertEquals(7, ((Number) linha.get("qt_votos")).intValue());
        assertEquals("130001", linha.get("sq_candidato"));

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
           .append("QT_COMPARECIMENTO;QT_ABSTENCOES;QT_VOTOS_BRANCOS;QT_VOTOS_NULOS;")
           .append("NR_LOCAL_VOTACAO;NM_LOCAL_VOTACAO;DS_LOCAL_VOTACAO_ENDERECO\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;10;1;100;80;20;3;2;1082;ESCOLA A;RUA B, 10\n");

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
                "select * from bruto_detalhe_votacao_secao "
                        + "where uf = 'MG' and nr_secao = 10");
        assertEquals(100, ((Number) linha.get("qt_aptos")).intValue());
        assertEquals(80, ((Number) linha.get("qt_comparecimento")).intValue());
        assertEquals(20, ((Number) linha.get("qt_abstencoes")).intValue());
        assertEquals(3, linha.get("qt_brancos"));
        assertEquals(2, linha.get("qt_nulos"));
        assertEquals(1082, linha.get("nr_local_votacao"));
        assertEquals("ESCOLA A", linha.get("nm_local_votacao"));
        assertEquals("RUA B, 10", linha.get("ds_local_votacao_endereco"));
    }

    @Test
    void zipComUmCsvPorUfMantemTodasAsUfsEIgnoraOBrasil() throws Exception {
        String cabecalho = "SG_UF;CD_MUNICIPIO;NM_MUNICIPIO;NR_ZONA;NR_TURNO;CD_CARGO;SQ_CANDIDATO;"
                + "NR_CANDIDATO;NM_CANDIDATO;QT_VOTOS_NOMINAIS\n";
        String ac = "AC;1490;XAPURI;2;1;6;1;1010;JOSÉ;5\n";
        String sp = "SP;71072;SÃO PAULO;1;1;6;2;1010;MARIA;8\n";
        Map<String, byte[]> entradas = new java.util.LinkedHashMap<>();
        // o TSE publica em Latin-1; UTF-8 tambem precisa funcionar
        entradas.put("c_2026_AC.csv", (cabecalho + ac).getBytes(StandardCharsets.ISO_8859_1));
        entradas.put("c_2026_BRASIL.csv", (cabecalho + ac + sp).getBytes(StandardCharsets.ISO_8859_1));
        entradas.put("c_2026_SP.csv", (cabecalho + sp).getBytes(StandardCharsets.UTF_8));
        Path zip = FixturesCarga.zipComEntradas(pastaTemporaria, "munzona.zip", entradas);
        FixturesCarga.inserirArquivo(catalogo, "res-mz", "resultados-2026", "munzona",
                zip.toUri().toString(), "csv", "votacao_candidato_munzona", null, null);

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipCsv(FixturesCarga.buscar(catalogo, "res-mz"), entrada);
        }

        assertEquals(List.of("AC XAPURI JOSÉ 5", "SP SÃO PAULO MARIA 8"), jdbc.queryForList("""
                select concat_ws(' ', uf, nm_municipio, nm_candidato, qt_votos)
                from bruto_votacao_candidato_munzona order by uf""", String.class));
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
