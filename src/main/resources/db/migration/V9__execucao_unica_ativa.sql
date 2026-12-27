-- Garantia de execucao unica em nivel de banco: o indice parcial so possui
-- entradas para execucoes no estado EXECUTANDO, logo existe no maximo uma
-- execucao ativa por vez, mesmo com mais de uma instancia da aplicacao.

create unique index uq_carga_execucao_unica_ativa
    on carga_execucao (id)
    where estado = 'EXECUTANDO';
