package br.com.urna.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Dispara tarefas de carga no executor assincrono dedicado. Bean separado do
 * OrquestracaoService garante que a chamada atravesse o proxy do @Async (a
 * anotacao nao tem efeito em auto-invocacao dentro do mesmo bean).
 */
@Component
public class CargaDisparador {

    private static final Logger log = LoggerFactory.getLogger(CargaDisparador.class);

    @Async("cargaExecutor")
    public void disparar(Runnable tarefa) {
        try {
            tarefa.run();
        } catch (Throwable t) {
            log.error("falha nao tratada na execucao da carga", t);
        }
    }
}
