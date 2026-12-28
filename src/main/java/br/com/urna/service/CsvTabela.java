package br.com.urna.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Especificacao de tabela bruta para COPY: colunas SQL fixas + mapper de linha
 * CSV (cabecalho detectado dinamicamente). So a correspondencia, sem colunas
 * proprias, guarda a linha inteira em payload.
 */
public final class CsvTabela {

    public record Espec(String tabela, String[] colunas, Mapper mapper) {
    }

    /** Linha CSV ja casada com o cabecalho. */
    public static final class Linha {
        /** Marcadores do TSE para "sem valor". */
        private static final Set<String> NULOS = Set.of("#NULO#", "#NULO", "#NE#", "#NE", "-1");

        private final Map<String, Integer> indices;
        private final String[] valores;

        Linha(Map<String, Integer> indices, String[] valores) {
            this.indices = indices;
            this.valores = valores;
        }

        /** Posicao de cada coluna; calculada uma vez por arquivo. */
        static Map<String, Integer> indexar(String[] cabecalho) {
            Map<String, Integer> indices = new LinkedHashMap<>();
            for (int i = 0; i < cabecalho.length; i++) {
                indices.put(cabecalho[i].trim().toUpperCase(), i);
            }
            return indices;
        }

        public String texto(String... chaves) {
            for (String chave : chaves) {
                Integer idx = indices.get(chave);
                if (idx != null && idx < valores.length) {
                    String valor = valores[idx];
                    if (valor != null && !valor.isBlank() && !NULOS.contains(valor.trim())) {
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
            return valor.replace(".", "").replace(",", ".");
        }

        /** Soma das colunas informadas, ou null se nenhuma tiver valor. */
        public String soma(String... chaves) {
            Long total = null;
            for (String chave : chaves) {
                String valor = numero(chave);
                if (valor != null) {
                    total = (total == null ? 0 : total) + Long.parseLong(valor);
                }
            }
            return total == null ? null : total.toString();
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
                            "qt_votos", "sq_candidato"},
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
                            l.numero("SQ_CANDIDATO")});

            case "votacao_candidato_munzona" -> new Espec("bruto_votacao_candidato_munzona",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "turno",
                            "cd_cargo", "sq_candidato", "nr_candidato", "nm_candidato", "nr_partido",
                            "sg_partido", "qt_votos"},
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
                            l.numero("QT_VOTOS", "QT_VOTOS_NOMINAIS")});

            case "votacao_partido_munzona" -> new Espec("bruto_votacao_partido_munzona",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "turno",
                            "nr_partido", "sg_partido", "qt_votos"},
                    (arquivoId, l) -> new String[] {
                            String.valueOf(arquivoId),
                            l.texto("SG_UF", "UF"),
                            l.numero("CD_MUNICIPIO", "CD_MUNICIPIO_TSE"),
                            l.texto("NM_MUNICIPIO"),
                            l.numero("NR_ZONA"),
                            l.numero("NR_TURNO"),
                            l.numero("NR_PARTIDO"),
                            l.texto("SG_PARTIDO"),
                            l.soma("QT_VOTOS", "QT_TOTAL_VOTOS_LEG_VALIDOS", "QT_VOTOS_NOMINAIS_VALIDOS")});

            case "detalhe_votacao_munzona" -> new Espec("bruto_detalhe_votacao_munzona",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "turno",
                            "cd_cargo", "qt_aptos", "qt_comparecimento", "qt_abstencoes", "qt_brancos",
                            "qt_nulos", "qt_anulados"},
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
                            l.numero("QT_BRANCOS", "QT_VOTOS_BRANCOS"),
                            l.numero("QT_NULOS", "QT_TOTAL_VOTOS_NULOS"),
                            l.numero("QT_ANULADOS", "QT_TOTAL_VOTOS_ANULADOS")});

            case "detalhe_votacao_secao" -> new Espec("bruto_detalhe_votacao_secao",
                    new String[] {"arquivo_id", "uf", "cd_municipio", "nm_municipio", "nr_zona", "nr_secao",
                            "turno", "cd_cargo", "qt_aptos", "qt_comparecimento", "qt_abstencoes",
                            "qt_brancos", "qt_nulos", "qt_anulados", "nr_local_votacao",
                            "nm_local_votacao", "ds_local_votacao_endereco"},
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
                            l.numero("QT_BRANCOS", "QT_VOTOS_BRANCOS"),
                            l.numero("QT_NULOS", "QT_VOTOS_NULOS"),
                            l.numero("QT_ANULADOS", "QT_VOTOS_ANULADOS_APU_SEP"),
                            l.numero("NR_LOCAL_VOTACAO"),
                            l.texto("NM_LOCAL_VOTACAO"),
                            l.texto("DS_LOCAL_VOTACAO_ENDERECO")});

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
