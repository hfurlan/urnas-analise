package br.com.urna.service;

import br.com.urna.domain.Camada;
import br.com.urna.domain.TipoRecurso;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Classificacao pura de recursos do catalogo em camada/tipo/UF/turno a partir
 * do padrao de URL e nome do recurso (regra central do inventario).
 */
public final class ResourceClassifier {

    private static final Pattern UF_PADRAO = Pattern.compile("_(\\d{4})_([A-Za-z]{2})\\.[Zz][Ii][Pp]");
    private static final Pattern UF_PADRAO_BWEB = Pattern.compile("_([A-Za-z]{2})_(\\d{8})");
    private static final Pattern TURNO_PADRAO = Pattern.compile("_(\\d)[Tt]_");

    private ResourceClassifier() {
    }

    public static TipoRecurso classificar(String dataset, String nomeRecurso, String url) {
        String alvo = (url == null || url.isBlank()) ? "" : url.toLowerCase(Locale.ROOT);
        String nome = nomeRecurso == null ? "" : nomeRecurso.toLowerCase(Locale.ROOT);
        String datasetSlug = dataset == null ? "" : dataset.toLowerCase(Locale.ROOT);
        String juncao = alvo + "|" + nome;

        Integer turno = extrairTurno(juncao);
        String uf = extrairUf(juncao);

        if (datasetSlug.contains("boletim-de-urna") || alvo.contains("/buweb/")) {
            return new TipoRecurso(Camada.BU, "bweb", uf, turno);
        }
        if (datasetSlug.contains("arquivos-transmitidos") || juncao.contains("transmitidos")) {
            return new TipoRecurso(Camada.TRANSMITIDOS, "transmitidos", uf, turno);
        }
        if (datasetSlug.contains("gedai") || juncao.contains("gedai")) {
            return new TipoRecurso(Camada.GEDAI, "gedai_log", uf, turno);
        }
        if (datasetSlug.contains("correspondencia") || juncao.contains("correspond")) {
            return new TipoRecurso(Camada.CORRESPONDENCIA, "correspondencia", uf, turno);
        }
        if (alvo.contains("/votacao_secao/")) {
            return new TipoRecurso(Camada.CSV, "votacao_secao", uf, turno);
        }
        if (alvo.contains("/votacao_candidato_munzona/")) {
            return new TipoRecurso(Camada.CSV, "votacao_candidato_munzona", uf, turno);
        }
        if (alvo.contains("/votacao_partido_munzona/")) {
            return new TipoRecurso(Camada.CSV, "votacao_partido_munzona", uf, turno);
        }
        if (alvo.contains("/detalhe_votacao_secao/")) {
            return new TipoRecurso(Camada.CSV, "detalhe_votacao_secao", uf, turno);
        }
        if (alvo.contains("/detalhe_votacao_munzona/")) {
            return new TipoRecurso(Camada.CSV, "detalhe_votacao_munzona", uf, turno);
        }
        if (alvo.contains("/relatorio_resultado_totalizacao/")) {
            return new TipoRecurso(Camada.CSV, "relatorio_totalizacao", uf, turno);
        }
        if (alvo.contains("/historicototalizacao/")) {
            return new TipoRecurso(Camada.CSV, "historico_totalizacao", uf, turno);
        }
        if (alvo.endsWith(".sha512")) {
            return new TipoRecurso(Camada.LOG, "checksum", uf, turno);
        }
        return new TipoRecurso(Camada.LOG, "outro", uf, turno);
    }

    private static String extrairUf(String juncao) {
        Matcher m = UF_PADRAO.matcher(juncao);
        if (m.find()) {
            return m.group(2).toUpperCase(Locale.ROOT);
        }
        Matcher bweb = UF_PADRAO_BWEB.matcher(juncao);
        if (bweb.find()) {
            String uf = bweb.group(1).toUpperCase(Locale.ROOT);
            if (uf.length() == 2 && Character.isLetter(uf.charAt(0)) && Character.isLetter(uf.charAt(1))) {
                return uf;
            }
        }
        return null;
    }

    private static Integer extrairTurno(String juncao) {
        Matcher m = TURNO_PADRAO.matcher(juncao);
        if (m.find()) {
            try {
                return Integer.valueOf(m.group(1));
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }
}
