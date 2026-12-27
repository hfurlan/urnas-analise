-- A carga e sempre completa: os filtros por turno/camada/UF deixaram de existir.

alter table carga_execucao
    drop column turnos,
    drop column camadas,
    drop column ufs;

-- O indice da V9 era unico sobre id (ja unico por ser chave primaria) e por
-- isso nao impedia duas execucoes ativas. Sobre estado, com o filtro parcial,
-- so cabe uma linha EXECUTANDO.

drop index uq_carga_execucao_unica_ativa;

update carga_execucao set estado = 'ABORTADA', atualizado_em = now()
where estado = 'EXECUTANDO';

create unique index uq_carga_execucao_unica_ativa
    on carga_execucao (estado)
    where estado = 'EXECUTANDO';
