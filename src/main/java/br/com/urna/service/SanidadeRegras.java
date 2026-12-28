package br.com.urna.service;

/** Regras puras de sanidade (testaveis isoladamente). */
public final class SanidadeRegras {

    private SanidadeRegras() {
    }

    public static boolean comparecimentoExcedeAptos(Integer aptos, Integer comparecimento) {
        return aptos != null && comparecimento != null && comparecimento > aptos;
    }

    public static boolean votosExcedemAptos(Integer votos, Integer aptos) {
        return votos != null && aptos != null && votos > aptos;
    }

    public static boolean somaDivergente(long esperado, long obtido) {
        return esperado != obtido;
    }

    public static String severidadePara(String tipo) {
        return switch (tipo) {
            case "comparecimento-maior-aptos", "votos-maiores-aptos",
                 "votos-diferentes-comparecimento" -> "ALTA";
            case "bu-ausente", "bu-duplicado", "munzona-inconsistente" -> "MEDIA";
            default -> "INFO";
        };
    }
}
