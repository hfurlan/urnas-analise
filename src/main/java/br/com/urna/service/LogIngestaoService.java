package br.com.urna.service;

import br.com.urna.domain.ArquivoCatalogo;
import br.com.urna.repository.CargaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Ingestao dos eventos de log das urnas (pacotes transmitidos) com resumo
 * pre-agregado por urna. Extracao defensiva: objetos com campo de data/hora e
 * campo descritivo de evento viram urna_log_evento.
 */
@Service
public class LogIngestaoService {

    private final JdbcTemplate jdbc;
    private final CargaRepository carga;
    private final ObjectMapper mapper = new ObjectMapper();

    public LogIngestaoService(JdbcTemplate jdbc, CargaRepository carga) {
        this.jdbc = jdbc;
        this.carga = carga;
    }

    public void ingestarEntradaLog(ArquivoCatalogo arquivo, InputStream entrada, String nomeEntrada) {
        List<Object[]> eventos = new ArrayList<>();
        try {
            JsonNode raiz = mapper.readTree(new String(entrada.readAllBytes(), StandardCharsets.UTF_8));
            coletarEventos(raiz, arquivo.id(), eventos, new HashMap<>());
        } catch (Exception e) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "log-invalido",
                    nomeEntrada + " :: " + e.getMessage(), 1);
            return;
        }
        jdbc.update("delete from urna_log_evento where arquivo_id = ?", arquivo.id());
        jdbc.batchUpdate("""
                insert into urna_log_evento (arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno,
                        urna_serial, tipo, ocorrido_em, detalhe)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                """, eventos);
        jdbc.update("""
                insert into urna_log_resumo (arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno,
                        urna_serial, total_eventos, total_erros, ultimo_evento_em)
                select arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno, urna_serial,
                       count(*) as total_eventos,
                       count(*) filter (where lower(tipo) like '%erro%') as total_erros,
                       max(ocorrido_em) as ultimo_evento_em
                from urna_log_evento where arquivo_id = ?
                group by arquivo_id, uf, cd_municipio, nr_zona, nr_secao, turno, urna_serial
                on conflict (uf, cd_municipio, nr_zona, nr_secao, turno, urna_serial) do update set
                    arquivo_id = excluded.arquivo_id,
                    total_eventos = excluded.total_eventos,
                    total_erros = excluded.total_erros,
                    ultimo_evento_em = excluded.ultimo_evento_em
                """, arquivo.id());
        if (eventos.isEmpty()) {
            carga.rejeitar(arquivo.id(), arquivo.camadaCodigo(), "log-sem-eventos-reconhecidos",
                    nomeEntrada, 1);
        }
    }

    private void coletarEventos(JsonNode no, long arquivoId, List<Object[]> eventos,
                                Map<String, String> contexto) {
        if (no.isObject()) {
            String tipo = null;
            String momento = null;
            String uf = contexto.getOrDefault("uf", null);
            Integer municipio = inteiro(contexto.getOrDefault("cd_municipio", null));
            Integer zona = inteiro(contexto.getOrDefault("nr_zona", null));
            Integer secao = inteiro(contexto.getOrDefault("nr_secao", null));
            Integer turno = inteiro(contexto.getOrDefault("turno", null));
            String urna = contexto.getOrDefault("urna_serial", null);

            Map<String, String> novos = new HashMap<>(contexto);
            for (Iterator<Map.Entry<String, JsonNode>> campos = no.fields(); campos.hasNext(); ) {
                Map.Entry<String, JsonNode> campo = campos.next();
                String nome = campo.getKey().toLowerCase(Locale.ROOT);
                JsonNode valor = campo.getValue();
                if (!valor.isValueNode()) {
                    continue;
                }
                String texto = valor.asText("");
                if (nome.contains("evento") || nome.contains("descricao") || nome.contains("tipo")) {
                    tipo = texto;
                }
                if (nome.contains("datahora") || nome.contains("horario") || nome.contains("timestamp")
                        || nome.startsWith("dt_") || nome.contains("data_hora")) {
                    momento = texto;
                }
                if (nome.equals("sg_uf") || nome.equals("uf")) {
                    novos.put("uf", texto);
                }
                if (nome.contains("municipio")) {
                    novos.put("cd_municipio", texto);
                }
                if (nome.contains("zona")) {
                    novos.put("nr_zona", texto);
                }
                if (nome.contains("secao")) {
                    novos.put("nr_secao", texto);
                }
                if (nome.contains("turno")) {
                    novos.put("turno", texto);
                }
                if (nome.contains("urna") || nome.contains("serie")) {
                    novos.put("urna_serial", texto);
                }
            }
            if (tipo != null && momento != null) {
                eventos.add(new Object[] {arquivoId, uf, municipio, zona, secao, turno, urna,
                        tipo, paraTimestamp(momento), "{}"});
            }
            for (Iterator<Map.Entry<String, JsonNode>> campos = no.fields(); campos.hasNext(); ) {
                Map.Entry<String, JsonNode> campo = campos.next();
                coletarEventos(campo.getValue(), arquivoId, eventos, novos);
            }
        } else if (no.isArray()) {
            for (JsonNode filho : no) {
                coletarEventos(filho, arquivoId, eventos, contexto);
            }
        }
    }

    private static Timestamp paraTimestamp(String texto) {
        if (texto == null) {
            return null;
        }
        List<String> formatos = List.of(
                texto.replace(' ', 'T') + (texto.contains("T") ? "" : ":00Z"),
                texto.replace(' ', 'T'));
        for (String candidato : formatos) {
            try {
                return Timestamp.from(OffsetDateTime.parse(candidato).toInstant());
            } catch (DateTimeParseException ignore) {
                // tenta proximo formato
            }
        }
        return null;
    }

    private static Integer inteiro(String texto) {
        if (texto == null) {
            return null;
        }
        try {
            return Integer.valueOf(texto.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
