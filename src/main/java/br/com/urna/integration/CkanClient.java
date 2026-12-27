package br.com.urna.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Cliente da API CKAN do portal de dados abertos do TSE
 * (dadosabertos.tse.jus.br).
 */
@Component
public class CkanClient {

    private final RestClient rest;
    private final ObjectMapper mapper = new ObjectMapper();

    public CkanClient(br.com.urna.config.AppProperties props) {
        this.rest = RestClient.builder()
                .baseUrl(props.catalogoBaseUrl())
                .build();
    }

    /** Retorna o JSON completo de package_show para o dataset informado. */
    public JsonNode packageShow(String datasetSlug) {
        String corpo = rest.get()
                .uri(URI.create("/api/3/action/package_show?id=" + datasetSlug))
                .retrieve()
                .body(String.class);
        return ler(corpo).path("result");
    }

    /** Busca datasets por palavra-chave (usado para descobrir slugs variaveis). */
    public JsonNode packageSearch(String query, int linhas) {
        String uri = "/api/3/action/package_search?q=" + query.replace(" ", "+")
                + "&rows=" + linhas + "&sort=name+asc";
        String corpo = rest.get().uri(URI.create(uri)).retrieve().body(String.class);
        return ler(corpo).path("result").path("results");
    }

    private JsonNode ler(String corpo) {
        try {
            return mapper.readTree(corpo);
        } catch (Exception e) {
            throw new IllegalStateException("Resposta CKAN invalida", e);
        }
    }
}
