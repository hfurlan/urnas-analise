package br.com.urna.controller;

import br.com.urna.service.CargaService;
import br.com.urna.service.CatalogoService;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/carga")
public class CargaController {

    private static final String ANO_PADRAO = "2026";

    private final CatalogoService catalogo;
    private final CargaService carga;

    public CargaController(CatalogoService catalogo, CargaService carga) {
        this.catalogo = catalogo;
        this.carga = carga;
    }

    @PostMapping("/catalogo/atualizar")
    public Map<String, Object> atualizarCatalogo(@RequestParam(defaultValue = ANO_PADRAO) int ano) {
        return Map.of("ano", ano, "recursos", catalogo.atualizar(ano));
    }

    /**
     * Inicia ou retoma a carga completa em background; o progresso fica em
     * /status e /execucoes/{id}.
     */
    @PostMapping("/iniciar")
    public ResponseEntity<Map<String, Object>> iniciar(@RequestParam(defaultValue = ANO_PADRAO) int ano) {
        try {
            long execucao = carga.iniciar(ano);
            return ResponseEntity.accepted()
                    .header("Location", "/api/carga/execucoes/" + execucao)
                    .body(Map.of("execucao", execucao, "ano", ano));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("erro", e.getMessage()));
        }
    }

    @PostMapping("/parar")
    public Map<String, Object> parar() {
        carga.parar();
        return Map.of("parada", true);
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return carga.status();
    }

    /** Detalhe (estado/progresso) de uma execucao especifica, alvo do Location retornado por /iniciar. */
    @GetMapping("/execucoes/{id}")
    public ResponseEntity<Map<String, Object>> execucao(@PathVariable long id) {
        Map<String, Object> detalhe = carga.detalheExecucao(id);
        if (detalhe == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(detalhe);
    }

    /** Zona destrutiva: apaga todos os dados carregados. */
    @PostMapping("/reiniciar")
    public ResponseEntity<Map<String, Object>> reiniciar(@RequestParam(defaultValue = "false") boolean confirmar) {
        if (!confirmar) {
            return ResponseEntity.badRequest().body(Map.of("erro", "reinicializacao exige confirmar=true"));
        }
        try {
            carga.reiniciar();
            return ResponseEntity.ok(Map.of("reiniciado", true));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("erro", e.getMessage()));
        }
    }
}
