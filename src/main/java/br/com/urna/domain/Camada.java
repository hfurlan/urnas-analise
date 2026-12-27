package br.com.urna.domain;

/** Camadas de carga reconhecidas; a ordem de declaracao e a ordem de execucao da carga. */
public enum Camada {
    CSV("csv"),
    CORRESPONDENCIA("correspondencia"),
    GEDAI("gedai"),
    BU("bu"),
    TRANSMITIDOS("transmitidos"),
    LOG("log");

    private final String codigo;

    Camada(String codigo) {
        this.codigo = codigo;
    }

    public String codigo() {
        return codigo;
    }

    public static Camada fromCodigo(String codigo) {
        for (Camada c : values()) {
            if (c.codigo.equalsIgnoreCase(codigo)) {
                return c;
            }
        }
        throw new IllegalArgumentException("Camada desconhecida: " + codigo);
    }
}
