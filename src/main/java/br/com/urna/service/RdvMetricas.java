package br.com.urna.service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Calculo puro das metricas RDV por urna/cargo (testavel isoladamente). */
public final class RdvMetricas {

    public record Metricas(
            int totalVotos,
            String primeiroVotoEm,
            String ultimoVotoEm,
            long duracaoSegundos,
            Map<String, Long> histogramaIntervalos,
            Map<String, Long> votosPorMinuto) {
    }

    private RdvMetricas() {
    }

    public static Metricas calcular(List<OffsetDateTime> momentos) {
        List<OffsetDateTime> ordenados = new ArrayList<>(momentos);
        ordenados.sort(OffsetDateTime::compareTo);
        Map<String, Long> histograma = new LinkedHashMap<>();
        histograma.put("0-1s", 0L);
        histograma.put("1-3s", 0L);
        histograma.put("3-10s", 0L);
        histograma.put("10s+", 0L);
        Map<String, Long> porMinuto = new LinkedHashMap<>();
        for (int i = 0; i < ordenados.size(); i++) {
            OffsetDateTime atual = ordenados.get(i);
            porMinuto.merge(chaveMinuto(atual), 1L, Long::sum);
            if (i > 0) {
                long intervalo = Duration.between(ordenados.get(i - 1), atual).toMillis();
                String faixa = intervalo <= 1000 ? "0-1s"
                        : intervalo <= 3000 ? "1-3s"
                        : intervalo <= 10000 ? "3-10s"
                        : "10s+";
                histograma.merge(faixa, 1L, Long::sum);
            }
        }
        if (ordenados.isEmpty()) {
            return new Metricas(0, null, null, 0L, histograma, porMinuto);
        }
        OffsetDateTime primeiro = ordenados.getFirst();
        OffsetDateTime ultimo = ordenados.getLast();
        long duracao = Duration.between(primeiro, ultimo).toSeconds();
        return new Metricas(ordenados.size(), primeiro.toString(), ultimo.toString(),
                duracao, histograma, porMinuto);
    }

    private static String chaveMinuto(OffsetDateTime momento) {
        return String.format("%sT%02d:%02d", momento.toLocalDate(),
                momento.getHour(), momento.getMinute());
    }
}
