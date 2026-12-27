package br.com.urna.domain;

/** Camadas de carga reconhecidas pelo pipeline. */
public enum Camada {
    CSV("csv"),
    CORRESPONDENCIA("correspondencia"),
    GEDAI("gedai"),
    BU("bu"),
    TRANSMITIDOS("transmitidos"),
    RDV_VOTA("rdv-vota"),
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
