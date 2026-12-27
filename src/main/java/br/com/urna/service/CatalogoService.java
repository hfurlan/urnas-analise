package br.com.urna.service;

import br.com.urna.domain.TipoRecurso;
import br.com.urna.integration.CkanClient;
import br.com.urna.repository.CatalogoRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * Atualizacao do inventario de carga a partir do catalogo CKAN do TSE.
 * Os slugs base sao derivados do ano; slugs variaveis (transmitidos, gedai,
 * correspondencias) sao descobertos via package_search.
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

        String transmitidos = buscarSlug(ano, "transmitidos");
        if (transmitidos != null) {
            total += carregarDataset(transmitidos, ano);
        }
        for (String palavra : new String[] {"gedai", "correspondencias", "correspondencia"}) {
            String slug = buscarSlug(ano, palavra);
            if (slug != null) {
                total += carregarDataset(slug, ano);
            }
        }
        return total;
    }

    /** Descobre o slug de dataset que contenha a palavra-chave e o ano. */
    private String buscarSlug(int ano, String palavra) {
        try {
            JsonNode resultados = ckan.packageSearch(palavra + " " + ano, 20);
            for (JsonNode dataset : resultados) {
                String nome = dataset.path("name").asText("");
                if (nome.toLowerCase(Locale.ROOT).contains(palavra.toLowerCase(Locale.ROOT))
                        && nome.contains(String.valueOf(ano))) {
                    return nome;
                }
            }
        } catch (Exception ignore) {
            // portal indisponivel ou termo sem resultados: seguimos sem essa camada
        }
        return null;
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

    public List<String> slugsEsperados(int ano) {
        List<String> slugs = new ArrayList<>();
        slugs.add("resultados-" + ano);
        slugs.add("resultados-" + ano + "-boletim-de-urna");
        return slugs;
    }
}
