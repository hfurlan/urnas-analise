package br.com.urna.domain;

/**
 * Classificacao de um recurso do catalogo: camada, tipo de arquivo, UF e turno
 * derivados do padrao de URL/nome do recurso.
 */
public record TipoRecurso(Camada camada, String tipo, String uf, Integer turno) {

    public static final String UF_BR = "BR";
}
