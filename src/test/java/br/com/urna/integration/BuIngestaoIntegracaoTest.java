package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CatalogoRepository;
import br.com.urna.service.BuIngestaoService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class BuIngestaoIntegracaoTest extends PostgresTestSupport {

    @Autowired
    BuIngestaoService ingestao;

    @Autowired
    CatalogoRepository catalogo;

    @BeforeEach
    void limpar() {
        limparTabelasDeDados();
    }

    private StringBuilder bwebCsv() {
        StringBuilder csv = new StringBuilder();
        csv.append("DT_ELEICAO;SG_UF;CD_MUNICIPIO;NM_MUNICIPIO;NR_ZONA;NR_SECAO;NR_TURNO;")
           .append("CD_CARGO_PERGUNTA;NR_VOTAVEL;NM_VOTAVEL;QT_VOTOS;QT_APTOS;QT_COMPARECIMENTO;")
           .append("QT_BRANCOS;QT_NULOS;QT_ANULADOS;NR_URNA_EFETIVADA;")
           .append("QT_ELEI_BIOM_SEM_HABILITACAO;DT_ABERTURA;DT_ENCERRAMENTO\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;10;1;1;10;Candidato A;7;20;16;1;2;0;1234;6;2026-10-04 06:00:01;2026-10-04 15:01:05\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;10;1;1;15;Candidato B;9;20;16;1;2;0;1234;6;2026-10-04 06:00:01;2026-10-04 15:01:05\n");
        csv.append("2026-10-04;MG;43100;Belo Horizonte;1;11;1;1;10;Candidato A;4;18;15;0;1;0;5678;6;2026-10-04 06:00:01;2026-10-04 15:01:05\n");
        return csv;
    }

    @Test
    void normalizaBoletinsEVotosComIdempotencia() throws Exception {
        Path zip = FixturesCarga.zipComEntradas(pastaTemporaria, "bweb_1t_MG.zip",
                Map.of("bweb_1t_MG_1.csv", FixturesCarga.csv(bwebCsv())));

        FixturesCarga.inserirArquivo(catalogo, "bu-mg", "resultados-2026-boletim-de-urna",
                "MG - Boletim de Urna - Primeiro turno", zip.toUri().toString(), "bu", "bweb",
                "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "bu-mg");

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipBweb(arquivo, entrada);
        }

        assertEquals(2L, jdbc.queryForObject(
                "select count(*) from boletim_urna", Long.class));
        assertEquals(3L, jdbc.queryForObject("select count(*) from bu_voto", Long.class));
        assertEquals(9, jdbc.queryForObject("""
                select sum(v.qt_votos) from bu_voto v join boletim_urna b on b.id = v.boletim_id
                where b.nr_secao = 10 and v.nr_votavel = '15'
                """, Integer.class));
        assertEquals(16, jdbc.queryForObject(
                "select qt_comparecimento from boletim_urna where nr_secao = 10", Integer.class));
        assertEquals("6 2026-10-04 06:00:01 2026-10-04 15:01:05", jdbc.queryForObject("""
                select concat_ws(' ', qt_biometria_sem_habilitacao, aberta_em, encerrada_em)
                from boletim_urna where nr_secao = 10""", String.class));
        assertEquals("1234", jdbc.queryForObject(
                "select urna_serial from boletim_urna where nr_secao = 10", String.class));
        assertEquals(3, jdbc.queryForObject(
                "select count(*) from bu_voto where cd_cargo = 1", Integer.class));

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipBweb(arquivo, entrada);
        }
        assertEquals(2L, jdbc.queryForObject("select count(*) from boletim_urna", Long.class));
        assertEquals(3L, jdbc.queryForObject("select count(*) from bu_voto", Long.class));
    }

    @Test
    void boletimGuardaOMaiorEleitoradoEntreOsCargos() throws Exception {
        StringBuilder csv = new StringBuilder();
        csv.append("SG_UF;CD_MUNICIPIO;NR_ZONA;NR_SECAO;NR_TURNO;CD_CARGO_PERGUNTA;NR_VOTAVEL;")
           .append("QT_VOTOS;QT_APTOS;QT_COMPARECIMENTO\n");
        csv.append("MG;43100;1;10;1;3;10;150;200;150\n");
        csv.append("MG;43100;1;10;1;1;10;165;220;165\n");
        csv.append("MG;43100;1;10;1;6;1010;150;200;150\n");
        Path zip = FixturesCarga.zipComEntradas(pastaTemporaria, "bweb_transito.zip",
                Map.of("transito.csv", FixturesCarga.csv(csv)));

        FixturesCarga.inserirArquivo(catalogo, "bu-transito", "resultados-2026-boletim-de-urna",
                "MG - Boletim de Urna - Primeiro turno", zip.toUri().toString(), "bu", "bweb", "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "bu-transito");

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipBweb(arquivo, entrada);
        }

        assertEquals("220 165", jdbc.queryForObject(
                "select concat_ws(' ', qt_aptos, qt_comparecimento) from boletim_urna", String.class));
        assertEquals(3L, jdbc.queryForObject("select count(*) from bu_voto", Long.class));
    }

    @Test
    void linhaSemChaveObrigatoriaGeraRejeitadoSemAbortar() throws Exception {
        StringBuilder csv = new StringBuilder();
        csv.append("DT_ELEICAO;SG_UF;CD_MUNICIPIO;NR_ZONA;NR_TURNO;CD_CARGO;QT_VOTOS\n");
        csv.append("2026-10-04;MG;43100;1;1;1;5\n");
        Path zip = FixturesCarga.zipComEntradas(pastaTemporaria, "bweb_ruim.zip",
                Map.of("ruim.csv", FixturesCarga.csv(csv)));

        FixturesCarga.inserirArquivo(catalogo, "bu-ruim", "resultados-2026-boletim-de-urna",
                "inválido", zip.toUri().toString(), "bu", "bweb", "MG", 1);
        ArquivoCatalogo arquivo = FixturesCarga.buscar(catalogo, "bu-ruim");

        try (var entrada = Files.newInputStream(zip)) {
            ingestao.ingestarZipBweb(arquivo, entrada);
        }

        assertEquals(0L, jdbc.queryForObject("select count(*) from boletim_urna", Long.class));
        assertEquals(1L, jdbc.queryForObject(
                "select count(*) from carga_rejeitado where motivo = 'linha-bweb-sem-chave'",
                Long.class));
    }
}
