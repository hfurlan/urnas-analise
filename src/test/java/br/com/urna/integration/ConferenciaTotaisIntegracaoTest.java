package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.urna.service.ResumoService;
import br.com.urna.service.analise.ConferenciaTotaisService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ConferenciaTotaisIntegracaoTest extends PostgresTestSupport {

    private static final long ARQUIVO_CSV = 9001L;
    private static final long ARQUIVO_CSV_MZ = 9002L;
    private static final long ARQUIVO_BU = 9003L;

    @Autowired
    ResumoService resumo;

    @Autowired
    ConferenciaTotaisService conferencia;

    @BeforeEach
    void limpar() {
        limparTabelasDeDados();
        jdbc.update("""
                insert into carga_arquivo (resource_id, dataset, nome, url, camada, tipo, uf, turno, ano)
                values ('csv-secao', 'resultados-2026', 'csv', 'http://x/votacao_secao.zip',
                        'csv', 'votacao_secao', 'MG', 1, 2026)
                """);
        jdbc.update("""
                insert into carga_arquivo (resource_id, dataset, nome, url, camada, tipo, uf, turno, ano)
                values ('csv-mz', 'resultados-2026', 'csv', 'http://x/munzona.zip',
                        'csv', 'votacao_candidato_munzona', 'MG', 1, 2026)
                """);
        jdbc.update("""
                insert into carga_arquivo (resource_id, dataset, nome, url, camada, tipo, uf, turno, ano)
                values ('bu-mg', 'resultados-2026-boletim-de-urna', 'bu', 'http://x/bweb.zip',
                        'bu', 'bweb', 'MG', 1, 2026)
                """);
    }

    private void popularDadosIguais() {
        jdbc.update("""
                insert into bruto_votacao_secao (arquivo_id, uf, cd_municipio, nm_municipio, nr_zona,
                        nr_secao, turno, cd_cargo, nr_votavel, nm_votavel, qt_votos)
                values (?, 'MG', 43100, 'Belo Horizonte', 1, 10, 1, 1, '10', 'Candidato A', 5),
                       (?, 'MG', 43100, 'Belo Horizonte', 1, 10, 1, 1, '15', 'Candidato B', 3)
                """, ARQUIVO_CSV, ARQUIVO_CSV);
        jdbc.update("""
                insert into bruto_votacao_candidato_munzona (arquivo_id, uf, cd_municipio, nm_municipio,
                        nr_zona, turno, cd_cargo, nr_candidato, nm_candidato, qt_votos)
                values (?, 'MG', 43100, 'Belo Horizonte', 1, 1, 1, '10', 'Candidato A', 5),
                       (?, 'MG', 43100, 'Belo Horizonte', 1, 1, 1, '15', 'Candidato B', 3)
                """, ARQUIVO_CSV_MZ, ARQUIVO_CSV_MZ);
        popularBoletim(5, 3);
    }

    private void popularBoletim(int votosA, int votosB) {
        jdbc.update("delete from bu_voto where arquivo_id = ?", ARQUIVO_BU);
        jdbc.update("delete from boletim_urna where arquivo_id = ?", ARQUIVO_BU);
        jdbc.update("""
                insert into boletim_urna (arquivo_id, uf, cd_municipio, nm_municipio, nr_zona, nr_secao,
                        turno, qt_aptos, qt_comparecimento)
                values (?, 'MG', 43100, 'Belo Horizonte', 1, 10, 1, 20, 8)
                """, ARQUIVO_BU);
        Long boletim = jdbc.queryForObject(
                "select id from boletim_urna where arquivo_id = ?", Long.class, ARQUIVO_BU);
        jdbc.update("""
                insert into bu_voto (boletim_id, arquivo_id, cd_cargo, nr_votavel, nm_votavel, qt_votos)
                values (?, ?, 1, '10', 'Candidato A', ?)
                """, boletim, ARQUIVO_BU, votosA);
        jdbc.update("""
                insert into bu_voto (boletim_id, arquivo_id, cd_cargo, nr_votavel, nm_votavel, qt_votos)
                values (?, ?, 1, '15', 'Candidato B', ?)
                """, boletim, ARQUIVO_BU, votosB);
    }

    @Test
    void dadosConsistentesNaoGeramAchadosDeDivergencia() {
        popularDadosIguais();
        resumo.atualizar();
        int achados = conferencia.executar();
        assertEquals(0, achados);
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from analise_achado where rotina = 'conferencia-totais'",
                Integer.class));
    }

    @Test
    void divergenciaEntreCsvBuGeraAchadoComDiferenca() {
        popularDadosIguais();
        popularBoletim(4, 3);

        resumo.atualizar();
        int total = conferencia.executar();
        assertTrue(total >= 1, "esperava ao menos um achado de divergencia csv-bu");

        List<Map<String, Object>> divergencias = jdbc.queryForList("""
                select * from analise_achado
                where rotina = 'conferencia-totais' and tipo = 'divergencia-csv-bu'
                """);
        assertEquals(1, divergencias.size());
        Map<String, Object> achado = divergencias.getFirst();
        assertEquals("MG", achado.get("uf"));
        assertEquals("Candidato A", String.valueOf(achado.get("candidato") == null
                ? achado.get("detalhe") : achado.get("candidato")));
        assertEquals(1.0, ((Number) achado.get("diferenca")).doubleValue());
    }

    /** Situacoes normais nos arquivos de 2026: nenhuma e divergencia. */
    @Test
    void brancosNulosLegendaECandidatoInvalidadoNaoSaoDivergencia() {
        popularDadosIguais();
        for (String[] voto : new String[][] {{"1", "95"}, {"1", "96"}, {"7", "10"}, {"1", "28"}}) {
            jdbc.update("""
                    insert into bruto_votacao_secao (arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno,
                            cd_cargo, nr_votavel, nm_votavel, qt_votos)
                    values (?, 'MG', 43100, 1, 10, 1, ?::integer, ?, 'x', 2)
                    """, ARQUIVO_CSV, voto[0], voto[1]);
            votoNoBoletim(Integer.parseInt(voto[0]), voto[1]);
        }
        votoNoBoletim(25, "195");
        resumo.atualizar();

        conferencia.executar();

        assertEquals("cargo-so-no-boletim INFO 25,votos-sem-candidato-valido INFO 1", jdbc.queryForObject("""
                select string_agg(tipo || ' ' || severidade || ' ' || cd_cargo, ',' order by tipo)
                from analise_achado
                """, String.class));
    }

    private void votoNoBoletim(int cargo, String votavel) {
        jdbc.update("""
                insert into bu_voto (boletim_id, arquivo_id, cd_cargo, nr_votavel, nm_votavel, qt_votos)
                select id, arquivo_id, ?, ?, 'x', 2 from boletim_urna where arquivo_id = ?
                """, cargo, votavel, ARQUIVO_BU);
    }

    @Test
    void ausenciaDeCamadaMunzonaGeraAchadoDeDivergencia() {
        jdbc.update("""
                insert into bruto_votacao_secao (arquivo_id, uf, cd_municipio, nm_municipio, nr_zona,
                        nr_secao, turno, cd_cargo, nr_votavel, nm_votavel, qt_votos)
                values (?, 'MG', 43100, 'Belo Horizonte', 1, 10, 1, 1, '10', 'Candidato A', 7)
                """, ARQUIVO_CSV);
        resumo.atualizar();
        int total = conferencia.executar();
        assertTrue(total >= 2, "esperava achados de csv-bu e de secao-munzona, obtive " + total);
        assertTrue(jdbc.queryForObject("""
                select count(*) > 0 from analise_achado
                where rotina = 'conferencia-totais' and tipo = 'divergencia-csv-bu'
                """, Boolean.class));
        assertTrue(jdbc.queryForObject("""
                select count(*) > 0 from analise_achado
                where rotina = 'conferencia-totais' and tipo = 'divergencia-secao-munzona'
                """, Boolean.class));
    }
}
