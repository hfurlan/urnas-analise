package br.com.urna.domain;

/** Estado de um recurso no inventario de carga. */
public enum EstadoArquivo {
    DESCOBERTO,
    BAIXANDO,
    BAIXADO,
    INGERIDO,
    ERRO
}
