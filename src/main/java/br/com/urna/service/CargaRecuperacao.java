package br.com.urna.service;

import br.com.urna.repository.CargaRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Na inicializacao da aplicacao, marca como ABORTADA toda execucao que ficou
 * presa no estado EXECUTANDO por queda de processo ou reinicio da JVM.
 */
@Component
public class CargaRecuperacao implements ApplicationRunner {

    private final CargaRepository carga;

    public CargaRecuperacao(CargaRepository carga) {
        this.carga = carga;
    }

    @Override
    public void run(ApplicationArguments args) {
        carga.abortarExecucoesOrfas();
    }
}
