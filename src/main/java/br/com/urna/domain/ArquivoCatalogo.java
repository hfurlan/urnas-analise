package br.com.urna.domain;

import br.com.urna.domain.Camada;
import br.com.urna.domain.EstadoArquivo;

/** Recurso do inventario de carga, tal como persistido em carga_arquivo. */
public record ArquivoCatalogo(
        Long id,
        String resourceId,
        String dataset,
        String nome,
        String url,
        String checksumUrl,
        Camada camada,
        String tipo,
        String uf,
        Integer turno,
        EstadoArquivo estado,
        String arquivoLocal) {

    public String camadaCodigo() {
        return camada == null ? null : camada.codigo();
    }
}
