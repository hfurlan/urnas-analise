package br.com.urna.integration;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CatalogoRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Utilidades das suítes integradas: criacao de arquivos e linhas de inventario. */
final class FixturesCarga {

    private FixturesCarga() {
    }

    static Path zipComEntradas(Path pasta, String nomeArquivo,
                               java.util.Map<String, byte[]> entradas) throws IOException {
        Path destino = pasta.resolve(nomeArquivo);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(destino))) {
            for (java.util.Map.Entry<String, byte[]> entrada : entradas.entrySet()) {
                zip.putNextEntry(new ZipEntry(entrada.getKey()));
                zip.write(entrada.getValue());
                zip.closeEntry();
            }
        }
        return destino;
    }

    static byte[] csv(StringBuilder conteudo) {
        return conteudo.toString().getBytes(StandardCharsets.UTF_8);
    }

    static long inserirArquivo(CatalogoRepository catalogo, String resourceId, String dataset,
                               String nome, String url, String camada, String tipo, String uf,
                               Integer turno) {
        catalogo.upsertRecurso(2026, resourceId, dataset, nome, url,
                br.com.urna.domain.Camada.fromCodigo(camada), tipo, uf, turno, url + ".sha512");
        return catalogo.listarPorResourceId(resourceId).getFirst().id();
    }

    static ArquivoCatalogo buscar(CatalogoRepository catalogo, String resourceId) {
        return catalogo.listarPorResourceId(resourceId).getFirst();
    }
}
