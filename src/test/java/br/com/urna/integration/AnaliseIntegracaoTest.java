package br.com.urna.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import br.com.urna.repository.CatalogoRepository;
import br.com.urna.service.analise.LogAnomaliasService;
import br.com.urna.service.analise.SanidadeService;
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
