package br.com.urna.service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Especificacao de tabela bruta para COPY: colunas SQL fixas + mapper de linha
 * CSV (cabecalho detectado dinamicamente). O payload guarda a linha inteira.
 */
public final class CsvTabela {

    public record Espec(String tabela, String[] colunas, Mapper mapper) {
    }

    /** Linha CSV ja casada com o cabecalho. */
    public static final class Linha {
        private final Map<String, Integer> indices;
        private final String[] valores;

        public Linha(String[] cabecalho, String[] valores) {
            this.indices = new LinkedHashMap<>();
            for (int i = 0; i < cabecalho.length; i++) {
                this.indices.put(cabecalho[i].trim().toUpperCase(), i);
            }
            this.valores = valores;
        }

        public String texto(String... chaves) {
            for (String chave : chaves) {
                Integer idx = indices.get(chave.trim().toUpperCase());
                if (idx != null && idx < valores.length) {
                    String valor = valores[idx];
                    if (valor != null && !valor.isBlank() && !"#NULO#".equalsIgnoreCase(valor.trim())
                            && !"-1".equals(valor.trim())) {
                        return valor.trim();
                    }
                }
            }
            return null;
        }

        public String numero(String... chaves) {
            String valor = texto(chaves);
            if (valor == null) {
                return null;
            }
            String limpo = valor.replace(".", "").replace(",", ".");
            return limpo;
        }

        public String[] valores() {
            return valores;
        }
    }

    @FunctionalInterface
    public interface Mapper {
        String[] mapear(long arquivoId, Linha linha);
    }

    private CsvTabela() {
    }

    public static Espec especPara(String tipo) {
        return switch (tipo) {
            case "votacao_secao" -> new Espec("bruto_votacao_secao",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "nr_secao",
                            "turno", "cd_cargo", "nr_votavel", "nm_votavel", "nr_partido", "sg_partido",
                            "qt_votos", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            l.numero("CD_MUNICIPIO", "CD_MUNICIPIO_TSE"),
                            l.texto("NM_MUNICIPIO"),
                            l.numero("NR_ZONA"),
                            l.numero("NR_SECAO", "NR_SECAO_1"),
                            l.numero("NR_TURNO", "CD_TURNO"),
                            l.numero("CD_CARGO", "CD_CARGO_PLEITO"),
                            l.texto("NR_VOTAVEL", "NR_VOTAVEL_1"),
                            l.texto("NM_VOTAVEL", "NM_VOTAVEL_1"),
                            l.numero("NR_PARTIDO"),
                            l.texto("SG_PARTIDO"),
                            l.numero("QT_VOTOS"),
                            payload(l)});

            case "votacao_candidato_munzona" -> new Espec("bruto_votacao_candidato_munzona",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "turno",
                            "cd_cargo", "sq_candidato", "nr_candidato", "nm_candidato", "nr_partido",
                            "sg_partido", "qt_votos", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            l.numero("CD_MUNICIPIO", "CD_MUNICIPIO_TSE"),
                            l.texto("NM_MUNICIPIO"),
                            l.numero("NR_ZONA"),
                            l.numero("NR_TURNO"),
                            l.numero("CD_CARGO", "CD_CARGO_PLEITO"),
                            l.numero("SQ_CANDIDATO"),
                            l.numero("NR_VOTAVEL", "NR_CANDIDATO"),
                            l.texto("NM_VOTAVEL", "NM_CANDIDATO", "NM_URNA_CANDIDATO"),
                            l.numero("NR_PARTIDO"),
                            l.texto("SG_PARTIDO"),
                            l.numero("QT_VOTOS"),
                            payload(l)});

            case "votacao_partido_munzona" -> new Espec("bruto_votacao_partido_munzona",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "turno",
                            "nr_partido", "sg_partido", "qt_votos", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            l.numero("CD_MUNICIPIO", "CD_MUNICIPIO_TSE"),
                            l.texto("NM_MUNICIPIO"),
                            l.numero("NR_ZONA"),
                            l.numero("NR_TURNO"),
                            l.numero("NR_PARTIDO"),
                            l.texto("SG_PARTIDO"),
                            l.numero("QT_VOTOS"),
                            payload(l)});

            case "detalhe_votacao_munzona" -> new Espec("bruto_detalhe_votacao_munzona",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "turno",
                            "cd_cargo", "qt_aptos", "qt_comparecimento", "qt_abstencoes", "qt_brancos",
                            "qt_nulos", "qt_anulados", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            l.numero("CD_MUNICIPIO", "CD_MUNICIPIO_TSE"),
                            l.texto("NM_MUNICIPIO"),
                            l.numero("NR_ZONA"),
                            l.numero("NR_TURNO"),
                            l.numero("CD_CARGO", "CD_CARGO_PLEITO"),
                            l.numero("QT_APTOS"),
                            l.numero("QT_COMPARECIMENTO"),
                            l.numero("QT_ABSTENCOES"),
                            l.numero("QT_BRANCOS"),
                            l.numero("QT_NULOS"),
                            l.numero("QT_ANULADOS"),
                            payload(l)});

            case "detalhe_votacao_secao" -> new Espec("bruto_detalhe_votacao_secao",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "nr_secao",
                            "turno", "cd_cargo", "qt_aptos", "qt_comparecimento", "qt_abstencoes",
                            "qt_brancos", "qt_nulos", "qt_anulados", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            l.numero("CD_MUNICIPIO", "CD_MUNICIPIO_TSE"),
                            l.texto("NM_MUNICIPIO"),
                            l.numero("NR_ZONA"),
                            l.numero("NR_SECAO", "NR_SECAO_1"),
                            l.numero("NR_TURNO"),
                            l.numero("CD_CARGO", "CD_CARGO_PLEITO"),
                            l.numero("QT_APTOS"),
                            l.numero("QT_COMPARECIMENTO"),
                            l.numero("QT_ABSTENCOES"),
                            l.numero("QT_BRANCOS"),
                            l.numero("QT_NULOS"),
                            l.numero("QT_ANULADOS"),
                            payload(l)});

            case "relatorio_totalizacao" -> new Espec("bruto_relatorio_totalizacao",
                    new String[] {"arquivo_id", "uf", "turno", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            l.numero("NR_TURNO"),
                            payload(l)});

            case "historico_totalizacao" -> new Espec("bruto_historico_totalizacao",
                    new String[] {"arquivo_id", "turno", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.numero("NR_TURNO"),
                            payload(l)});

            case "gedai_log" -> new Espec("bruto_gedai_log",
                    new String[] {"arquivo_id", "uf", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            payload(l)});

            case "correspondencia" -> new Espec("bruto_correspondencia",
                    new String[] {"arquivo_id", "uf", "turno", "payload"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            l.numero("NR_TURNO"),
                            payload(l)});

            default -> null;
        };
    }

    /** Payload JSON com a linha inteira (cabecalho -> valor). */
    static String payload(Linha linha) {
        String[] valores = linha.valores();
        StringBuilder sb = new StringBuilder("{");
        for (Map.Entry<String, Integer> entrada : linha.indices.entrySet()) {
            int idx = entrada.getValue();
            String valor = idx < valores.length ? valores[idx] : null;
            if (sb.length() > 1) {
                sb.append(',');
            }
            sb.append(CsvTabelaPayload.textoJson(entrada.getKey()))
              .append(':')
              .append(CsvTabelaPayload.textoJson(valor));
        }
        return sb.append('}').toString();
    }
}
