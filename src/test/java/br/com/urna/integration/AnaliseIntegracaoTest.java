package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.urna.config.AppProperties;
import br.com.urna.repository.AnaliseRepository;
import br.com.urna.repository.CatalogoRepository;
import br.com.urna.service.RelatorioService;
import br.com.urna.service.ResumoService;
import br.com.urna.service.analise.LogAnomaliasService;
import br.com.urna.service.analise.SanidadeService;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Sanidade e correspondencias com o formato real dos dados de 2026. */
@SpringBootTest
class AnaliseIntegracaoTest extends PostgresTestSupport {

    @Autowired
    SanidadeService sanidade;

    @Autowired
    LogAnomaliasService logs;

    @Autowired
    CatalogoRepository catalogo;

    @Autowired
    ResumoService resumo;

    @Autowired
    RelatorioService relatorio;

    @Autowired
    AnaliseRepository achados;

    @Autowired
    AppProperties props;

    @BeforeEach
    void limpar() {
        limparTabelasDeDados();
    }

    @Test
    void secaoNormalComVariosCargosNaoGeraAchado() {
        for (int secao = 1; secao <= 3; secao++) {
            secaoNormal(secao);
        }
        assertEquals(0, sanidade.executar());
    }

    @Test
    void acusaVotosQueNaoFechamComOComparecimentoDoCargo() {
        for (int secao = 1; secao <= 5; secao++) {
            secaoNormal(secao);
        }
        jdbc.update("update bruto_votacao_secao set qt_votos = 81 where nr_secao = 1 and cd_cargo = 1");
        jdbc.update("update bruto_votacao_secao set qt_votos = 101 where nr_secao = 2 and cd_cargo = 1");
        jdbc.update("delete from boletim_urna where nr_secao = 3");

        sanidade.executar();

        assertEquals("bu-ausente 3,votos-diferentes-comparecimento 1,votos-maiores-aptos 2", jdbc.queryForObject("""
                select string_agg(tipo || ' ' || nr_secao, ',' order by tipo) from analise_achado
                """, String.class));
    }

    @Test
    void correspondenciaUsaADivergenciaEAOrigemDoVotoDepoisDaRetificacao() {
        long original = correspondencia("original", "MG - Correspondência efetivada - Primeiro turno");
        long retificado = correspondencia("retificado", "Primeiro turno - Retificação");
        efetivada(original, 1, "", "U");
        efetivada(original, 2, "C", "U");
        efetivada(original, 3, "C", "C");
        efetivada(original, 4, "C", "U");
        efetivada(retificado, 4, "", "U");

        logs.executar();

        assertEquals("urna-diferente-da-esperada 2,voto-fora-do-fluxo-normal 3", jdbc.queryForObject("""
                select string_agg(tipo || ' ' || nr_secao, ',' order by tipo) from analise_achado
                """, String.class));
    }

    @Test
    void geraRelatorioComRankingDeTodasAsUfs() throws Exception {
        votosNoMunicipio("MG", 1, 90, 10);
        votosNoMunicipio("MG", 2, 10, 90);
        votosNoMunicipio("SP", 3, 60, 40);
        votosNoMunicipio("SP", 4, 50, 50);
        resumo.atualizar();

        long id = relatorio.gerar("2026");

        assertEquals("MG 0.4,SP 0.05", jdbc.queryForObject("""
                select string_agg(distinct uf || ' ' || round(diferenca::numeric, 2)::float8, ',')
                from analise_achado where rotina = 'perfil-estatistico'
                """, String.class));
        Path pasta = Path.of(props.reportsDir(), String.valueOf(id));
        // cabecalho + 2 candidatos em 4 municipios + os achados da conferencia, sem linha perdida
        assertEquals(1 + jdbc.queryForObject("select count(*) from analise_achado", Integer.class),
                Files.readAllLines(pasta.resolve("achados.csv")).size());
        assertTrue(Files.readString(pasta.resolve("index.html")).contains("ranking-desvio-participacao"));
        assertTrue(Files.size(pasta.resolve("relatorio.json")) > 0);
        assertEquals(1, achados.listarAchados("perfil-estatistico", null, 1).size());
    }

    private void votosNoMunicipio(String uf, int municipio, int votosA, int votosB) {
        for (String[] c : new String[][] {{"10", "" + votosA}, {"15", "" + votosB}}) {
            jdbc.update("""
                    insert into bruto_votacao_candidato_munzona (arquivo_id, uf, cd_municipio, nr_zona, turno,
                            cd_cargo, nr_candidato, nm_candidato, qt_votos)
                    values (1, ?, ?, 1, 1, 1, ?, 'x', ?::integer)""", uf, municipio, c[0], c[1]);
            jdbc.update("""
                    insert into bruto_votacao_secao (arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno,
                            cd_cargo, nr_votavel, qt_votos)
                    values (1, ?, ?, 1, 1, 1, 1, ?, ?::integer)""", uf, municipio, c[0], c[1]);
        }
    }

    /** 100 aptos e 80 votantes; no cargo de senador (5) cada um vota duas vezes. */
    private void secaoNormal(int secao) {
        for (int cargo : new int[] {1, 3, 5}) {
            jdbc.update("""
                    insert into bruto_detalhe_votacao_secao (arquivo_id, uf, cd_municipio, nr_zona, nr_secao,
                            turno, cd_cargo, qt_aptos, qt_comparecimento)
                    values (1, 'MG', 43100, 1, ?, 1, ?, 100, 80)""", secao, cargo);
            jdbc.update("""
                    insert into bruto_votacao_secao (arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno,
                            cd_cargo, nr_votavel, qt_votos)
                    values (1, 'MG', 43100, 1, ?, 1, ?, '10', ?)""", secao, cargo, cargo == 5 ? 160 : 80);
            jdbc.update("""
                    insert into bruto_detalhe_votacao_munzona (arquivo_id, uf, cd_municipio, nr_zona, turno,
                            cd_cargo, qt_aptos, qt_comparecimento)
                    values (1, 'MG', 43100, 1, 1, ?, 100, 80)""", cargo);
        }
        jdbc.update("""
                insert into boletim_urna (arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno)
                values (1, 'MG', 43100, 1, ?, 1)""", secao);
    }

    private long correspondencia(String id, String nome) {
        return FixturesCarga.inserirArquivo(catalogo, id, "correspondencias", nome, "http://localhost/" + id,
                "correspondencia", "correspondencia", "MG", 1);
    }

    private void efetivada(long arquivo, int secao, String divergencia, String origem) {
        jdbc.update("""
                insert into bruto_correspondencia (arquivo_id, uf, payload)
                values (?, 'MG', jsonb_build_object('CD_MUNICIPIO', '43100', 'NR_ZONA', '1',
                        'NR_SECAO', ?::text, 'TP_DIVERGENCIA', ?::text, 'CD_ORIGEM_VOTO', ?::text))
                """, arquivo, String.valueOf(secao), divergencia, origem);
    }
}
