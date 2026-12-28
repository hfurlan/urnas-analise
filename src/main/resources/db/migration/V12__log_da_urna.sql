-- O log real e texto dentro dos .jez dos pacotes transmitidos. As tabelas
-- antigas foram desenhadas para um JSON que o TSE nao publica e nunca foram
-- alimentadas.
drop table urna_log_evento;
drop table urna_log_resumo;
drop table rdv_metrica_urna;

-- Uma linha por urna/turno. Nenhum identificador de eleitor ou mesario e gravado.
create table urna_log (
    id                       bigserial primary key,
    arquivo_id               bigint not null,
    uf                       varchar(2) not null,
    cd_municipio             integer not null,
    nr_zona                  integer not null,
    nr_secao                 integer not null,
    turno                    smallint not null,
    urna_serial              varchar(20),
    -- habilitacao dos eleitores; as tres colunas seguintes somam qt_habilitados
    qt_habilitados           integer not null,
    qt_por_biometria         integer not null,
    qt_digital_nao_reconhecida integer not null, -- tentou a digital e foi liberado sem ela
    qt_sem_tentar_digital    integer not null,   -- liberado so com dado pessoal
    qt_liberados_mesario     integer not null,   -- liberacao com a digital do mesario
    qt_votos                 integer not null,
    qt_tentativas_digital    integer not null,
    qt_dado_nao_confere      integer not null,
    qt_ja_votou              integer not null,
    qt_suspensos             integer not null,
    maior_sequencia_sem_biometria integer not null,
    primeiro_voto            timestamp,
    ultimo_voto              timestamp,
    duracao_minima_seg       integer,            -- da habilitacao ao voto computado
    duracao_mediana_seg      integer,
    -- faixas de 15 minutos; a posicao 1 e a faixa_inicial (0 = meia-noite)
    faixa_inicial            smallint,
    habilitados_por_faixa    smallint[],
    sem_biometria_por_faixa  smallint[],
    -- contagem de cada mensagem: tipos[i] ocorreu quantidades[i] vezes
    tipos                    smallint[] not null,
    quantidades              integer[] not null,
    qt_logs_anteriores       smallint not null,  -- .jez aninhados (troca de urna ou de midia)
    -- onde reler o original dentro do zip do TSE (arquivo_id)
    entrada                  varchar(120) not null,
    entrada_posicao          bigint not null,
    entrada_tamanho          bigint not null,
    entrada_crc              bigint not null,
    bu_posicao               bigint,
    bu_tamanho               bigint,
    rdv_posicao              bigint,
    rdv_tamanho              bigint,
    constraint uq_urna_log_entrada unique (arquivo_id, entrada)
);

create index idx_urna_log_secao on urna_log (cd_municipio, nr_zona, nr_secao, turno);

create table urna_log_tipo (
    id       smallserial primary key,
    app      varchar(20) not null,
    nivel    varchar(20) not null,
    mensagem varchar(200) not null, -- digitos trocados por N
    constraint uq_urna_log_tipo unique (app, nivel, mensagem)
);

-- So o que foge do comum (alertas e erros), agrupado em faixas de 15 minutos.
create table urna_log_evento (
    log_id     bigint not null references urna_log (id) on delete cascade,
    faixa      smallint not null,
    tipo_id    smallint not null,
    quantidade smallint not null
);

create index idx_urna_log_evento_log on urna_log_evento (log_id);
create index idx_urna_log_evento_tipo on urna_log_evento (tipo_id);
