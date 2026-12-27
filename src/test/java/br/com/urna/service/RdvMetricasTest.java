package br.com.urna.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RdvMetricasTest {

    private static OffsetDateTime momento(String iso) {
        return OffsetDateTime.parse(iso);
    }

    @Test
    void listaVaziaProduzMetricaNula() {
        RdvMetricas.Metricas metricas = RdvMetricas.calcular(List.of());
        assertEquals(0, metricas.totalVotos());
        assertNull(metricas.primeiroVotoEm());
        assertEquals(0L, metricas.duracaoSegundos());
        assertEquals(Map.of("0-1s", 0L, "1-3s", 0L, "3-10s", 0L, "10s+", 0L),
                metricas.histogramaIntervalos());
        assertEquals(Map.of(), metricas.votosPorMinuto());
    }

    @Test
    void calculaTotalDuracaoEHistograma() {
        List<OffsetDateTime> momentos = List.of(
                momento("2026-10-04T09:00:00Z"),
                momento("2026-10-04T09:00:02Z"),
                momento("2026-10-04T09:00:20Z"),
                momento("2026-10-04T09:05:00Z"));
        RdvMetricas.Metricas metricas = RdvMetricas.calcular(momentos);
        assertEquals(4, metricas.totalVotos());
        assertEquals(300L, metricas.duracaoSegundos());
        assertEquals(Map.of("1-3s", 1L, "10s+", 2L, "0-1s", 0L, "3-10s", 0L),
                metricas.histogramaIntervalos());
        assertEquals(2, metricas.votosPorMinuto().size());
        assertEquals(3L, metricas.votosPorMinuto().get("2026-10-04T09:00"));
        assertEquals(1L, metricas.votosPorMinuto().get("2026-10-04T09:05"));
    }

    @Test
    void aceitaMomentosForaDeOrdem() {
        RdvMetricas.Metricas metricas = RdvMetricas.calcular(List.of(
                momento("2026-10-04T09:00:10Z"),
                momento("2026-10-04T09:00:00Z")));
        assertEquals(2, metricas.totalVotos());
        assertEquals(10L, metricas.duracaoSegundos());
        assertEquals(Map.of("3-10s", 1L, "0-1s", 0L, "1-3s", 0L, "10s+", 0L),
                metricas.histogramaIntervalos());
    }
}
