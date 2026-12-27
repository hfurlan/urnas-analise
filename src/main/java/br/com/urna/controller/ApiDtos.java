package br.com.urna.controller;

import java.util.List;

/** DTOs das APIs de carga. */
public final class ApiDtos {

    private ApiDtos() {
    }

    public record CargaRequest(Integer ano, List<Integer> turnos, List<String> camadas,
                               List<String> ufs) {
        public int anoOu(int padrao) {
            return ano == null ? padrao : ano;
        }
    }

    public record ReiniciarRequest(boolean confirmar, String escopo, String camada, Integer ano) {
    }
}
