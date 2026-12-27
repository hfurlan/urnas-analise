package br.com.urna.service;

import br.com.urna.domain.TipoRecurso;
import br.com.urna.integration.CkanClient;
import br.com.urna.repository.CatalogoRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Atualizacao do inventario de carga a partir do catalogo CKAN do TSE.
 * Os slugs base sao derivados do ano; os de correspondencias (um por turno) sao
 * descobertos via package_search.
 *
 * Os pacotes transmitidos ficam fora: sao cerca de 220 GB em formatos binarios
 * (.dat, .vsc, .jez) que os ingestores, escritos para JSON, nao interpretam.
 */
@Service
public class CatalogoService {

    private final CkanClient ckan;
    private final CatalogoRepository catalogo;

    public CatalogoService(CkanClient ckan, CatalogoRepository catalogo) {
        this.ckan = ckan;
        this.catalogo = catalogo;
    }

    public int atualizar(int ano) {
        int total = 0;
        total += carregarDataset("resultados-" + ano, ano);
        total += carregarDataset("resultados-" + ano + "-boletim-de-urna", ano);

        for (String slug : buscarSlugs(ano, "correspondencia")) {
            total += carregarDataset(slug, ano);
        }
        return total;
    }

    /** Todos os datasets cujo slug contenha a palavra-chave e o ano. */
    private List<String> buscarSlugs(int ano, String palavra) {
        List<String> slugs = new ArrayList<>();
        for (JsonNode dataset : ckan.packageSearch(palavra + " " + ano, 20)) {
            String slug = dataset.path("name").asText("");
            if (slug.contains(palavra) && slug.contains(String.valueOf(ano))) {
                slugs.add(slug);
            }
        }
        return slugs;
    }

    private int carregarDataset(String slug, int ano) {
        JsonNode dataset = ckan.packageShow(slug);
        int total = 0;
        for (JsonNode recurso : dataset.path("resources")) {
            String url = recurso.path("url").asText("");
            String nome = recurso.path("name").asText("");
            String resourceId = recurso.path("id").asText("");
            if (url.isBlank() || resourceId.isBlank()) {
                continue;
            }
            if (url.endsWith(".sha512")) {
                continue; // checksums sao derivados da propria url do recurso principal
            }
            String checksumUrl = url + ".sha512";
            TipoRecurso tipo = ResourceClassifier.classificar(slug, nome, url);
            if ("outro".equals(tipo.tipo()) || "checksum".equals(tipo.tipo())) {
                continue;
            }
            catalogo.upsertRecurso(ano, resourceId, slug, nome, url, tipo.camada(),
                    tipo.tipo(), tipo.uf(), tipo.turno(), checksumUrl);
            total++;
        }
        return total;
    }
}
