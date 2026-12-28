package br.com.urna.controller;

import br.com.urna.service.LogUrnaService;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/urnas")
public class UrnaController {

    private final LogUrnaService logs;

    public UrnaController(LogUrnaService logs) {
        this.logs = logs;
    }

    /** Log original da urna, buscado na hora no pacote do TSE. */
    @GetMapping("/{uf}/{municipio}/{zona}/{secao}/{turno}/log")
    public ResponseEntity<String> log(@PathVariable String uf, @PathVariable int municipio,
                                      @PathVariable int zona, @PathVariable int secao,
                                      @PathVariable int turno) throws Exception {
        return logs.original(uf.toUpperCase(Locale.ROOT), municipio, zona, secao, turno)
                .map(texto -> ResponseEntity.ok()
                        .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8)).body(texto))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
