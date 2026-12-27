package br.com.urna.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Propriedades gerais da aplicacao (prefixo "urna").
 *
 * @param catalogoBaseUrl URL base do portal CKAN do TSE.
 * @param stagingDir diretorio de area de transferencia para zips baixados.
 * @param reportsDir diretorio onde relatorios (JSON/CSV/HTML) sao gerados.
 * @param manterZips quando false, remove o zip apos ingestao confirmada.
 * @param marcaAguaBytes livre minimo em disco para iniciar novos downloads.
 * @param ordemCamadas ordem de execucao das camadas de carga.
 */
@ConfigurationProperties(prefix = "urna")
public record AppProperties(
        String catalogoBaseUrl,
        String stagingDir,
        String reportsDir,
        boolean manterZips,
        long marcaAguaBytes,
        List<String> ordemCamadas) {
}
