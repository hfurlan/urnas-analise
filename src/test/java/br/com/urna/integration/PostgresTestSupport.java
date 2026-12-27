package br.com.urna.integration;

import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Base compartilhada das suítes integradas: Postgres dedicado via Testcontainers. */
public abstract class PostgresTestSupport {

    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine")
                    .withDatabaseName("urnas")
                    .withUsername("urnas")
                    .withPassword("urnas");

    static {
        POSTGRES.start();
    }

    @TempDir
    static Path pastaTemporaria;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        registro.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registro.add("spring.datasource.username", POSTGRES::getUsername);
        registro.add("spring.datasource.password", POSTGRES::getPassword);
        registro.add("urna.staging-dir", () -> pastaTemporaria.resolve("staging").toString());
        registro.add("urna.reports-dir", () -> pastaTemporaria.resolve("reports").toString());
        registro.add("urna.marca-agua-bytes", () -> "0");
        registro.add("urna.manter-zips", () -> "true");
    }

    @Autowired
    JdbcTemplate jdbc;

    protected void limparTabelasDeDados() {
        jdbc.update("truncate table carga_rejeitado, carga_metadado, carga_checkpoint, carga_arquivo, "
                + "carga_execucao restart identity");
        jdbc.update("truncate table bu_voto, boletim_urna, urna_log_evento, urna_log_resumo, "
                + "rdv_metrica_urna, analise_achado, relatorio restart identity");
        jdbc.update("truncate table bruto_votacao_secao, bruto_votacao_candidato_munzona, "
                + "bruto_votacao_partido_munzona, bruto_detalhe_votacao_munzona, "
                + "bruto_detalhe_votacao_secao, bruto_relatorio_totalizacao, "
                + "bruto_historico_totalizacao, bruto_gedai_log, bruto_correspondencia restart identity");
        jdbc.update("truncate table candidato, partido, municipio, zona, secao, aptos restart identity");
    }
}
