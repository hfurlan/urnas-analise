package br.com.urna.controller;

import br.com.urna.service.RelatorioService;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/relatorios")
public class RelatorioController {

    private final RelatorioService relatorios;

    public RelatorioController(RelatorioService relatorios) {
        this.relatorios = relatorios;
    }

    @PostMapping("/gerar")
    public Map<String, Object> gerar(@RequestParam(required = false) String escopo) {
        long id = relatorios.gerar(escopo);
        return Map.of("id", id);
    }

    @GetMapping
    public List<Map<String, Object>> listar() {
        return relatorios.listar();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> obter(@PathVariable long id) {
        return relatorios.listar().stream()
                .filter(r -> ((Number) r.get("id")).longValue() == id)
                .findFirst()
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
