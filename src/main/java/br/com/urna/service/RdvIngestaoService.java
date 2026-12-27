package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CargaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Ingestao de RDV/VOTA com extracao apenas de metricas agregadas por urna/cargo.
 * O bruto nunca e retido por padrao (politica de disco).
 */
@Service
public class RdvIngestaoService {

    private final JdbcTemplate jdbc;
    private final CargaRepository carga;
    private final ObjectMapper mapper = new ObjectMapper();

    public RdvIngestaoService(JdbcTemplate jdbc, CargaRepository carga) {
        this.jdbc = jdbc;
        this.carga = carga;
    }

    public void ingestarEntrada(ArquivoCatalogo arquivo, InputStream entrada, String nomeEntrada,
                                Integer cargoPadrao) {
        List<OffsetDateTime> momentos = new ArrayList<>();
        Integer cargo = cargoPadrao;
        try {
            JsonNode raiz = mapper.readTree(new String(entrada.readAllBytes(), StandardCharsets.UTF_8));
            extrairMomentos(raiz, momentos);
            JsonNode campoCargo = raiz.findValue("cd_cargo");
            if (campoCargo != null && campoCargo.isNumber()) {
                cargo = campoCargo.asInt();
            }
        } catch (Exception e) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "rdv-invalido",
                    nomeEntrada + " :: " + e.getMessage(), 1);
            return;
        }
        RdvMetricas.Metricas metricas = RdvMetricas.calcular(momentos);
        jdbc.update("delete from rdv_metrica_urna where arquivo_id = ?", arquivo.id());
        jdbc.update("""
                insert into rdv_metrica_urna (arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno,
                        urna_serial, cd_cargo, total_votos, primeiro_voto_em, ultimo_voto_em,
                        duracao_segundos, histograma_intervalos, votos_por_minuto)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz, ?, ?::jsonb, ?::jsonb)
                """,
                arquivo.id(), arquivo.uf(), null, null, null, arquivo.turno(), null, cargo,
                metricas.totalVotos(),
                metricas.primeiroVotoEm(), metricas.ultimoVotoEm(), (int) metricas.duracaoSegundos(),
                jsonMapa(metricas.histogramaIntervalos()), jsonMapa(metricas.votosPorMinuto()));
        if (metricas.totalVotos() == 0) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "rdv-sem-momentos-reconhecidos",
                    nomeEntrada, 1);
        }
    }

    private void extrairMomentos(JsonNode no, List<OffsetDateTime> momentos) {
        if (no.isObject()) {
            for (Iterator<Map.Entry<String, JsonNode>> campos = no.fields(); campos.hasNext(); ) {
                Map.Entry<String, JsonNode> campo = campos.next();
                String nome = campo.getKey().toLowerCase(Locale.ROOT);
                JsonNode valor = campo.getValue();
                if (valor.isValueNode()
                        && (nome.contains("datahora") || nome.contains("timestamp")
                            || nome.startsWith("dt_") || nome.contains("horario"))) {
                    OffsetDateTime momento = parseMomento(valor.asText(null));
                    if (momento != null) {
                        momentos.add(momento);
                    }
                }
            }
        }
        for (JsonNode filho : no) {
            extrairMomentos(filho, momentos);
        }
    }

    private static OffsetDateTime parseMomento(String texto) {
        if (texto == null) {
            return null;
        }
        for (String candidato : new String[] {
                texto.replace(' ', 'T') + (texto.length() <= 16 ? ":00Z" : ""),
                texto.replace(' ', 'T')}) {
            try {
                return OffsetDateTime.parse(candidato);
            } catch (DateTimeParseException ignore) {
                // tenta proximo formato
            }
        }
        return null;
    }

    private static String jsonMapa(Map<String, Long> mapa) {
        StringBuilder sb = new StringBuilder("{");
        boolean primeiro = true;
        for (Map.Entry<String, Long> entrada : mapa.entrySet()) {
            if (!primeiro) {
                sb.append(',');
            }
            sb.append(CsvTabelaPayload.textoJson(entrada.getKey())).append(':')
              .append(entrada.getValue());
            primeiro = false;
        }
        return sb.append('}').toString();
    }
}
