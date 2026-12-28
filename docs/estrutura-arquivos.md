# Estrutura dos arquivos (portal de dados abertos do TSE)

Este documento descreve como os dados das urnas estão organizados no portal
[https://dadosabertos.tse.jus.br](https://dadosabertos.tse.jus.br) (CKAN) e como
cada estrutura é tratada pelo pipeline de carga. Todos os padrões abaixo foram
verificados contra os datasets de 2026 publicados no grupo "Resultados" durante o
planejamento; a descoberta em tempo de execução é feita pela API CKAN
(`package_show` / `package_search`), nunca por URLs fixas.

## 1. Visão geral por dataset

| Dataset (slug) | Camada | Conteúdo | Recursos (2026) |
|---|---|---|---|
| `resultados-{ano}` | CSV | CSVs de votação, apuração e relatórios de totalização | 63 |
| `resultados-{ano}-boletim-de-urna` | BU | Zips `bweb` por UF/turno com o Boletim de Urna em CSV | 112 |
| `resultados-{ano}-arquivos-transmitidos-para-totalizacao` | TRANSMITIDOS | Pacotes transmitidos; só os logs das urnas são lidos | 56 |
| `resultados-{ano}-logs-do-sistema-de-preparacao-das-urnas-eletronicas-gedai` | GEDAI | Logs do Gedai por UF/turno | por ano |
| `resultados-{ano}-correspondencias-esperadas-e-efetivadas-{turno}` | CORRESPONDENCIA | Correspondências esperadas/efetivadas por UF | por turno |

Cada dataset também publica checksums `.sha512` junto aos zips; o downloader
verifica o checksum quando o arquivo correspondente existe.

## 2. Camada CSV (dataset `resultados-{ano}`)

Zips com um CSV (ou um CSV por município) usando **ponto e vírgula** como
separador, com aspas duplas para valores que contêm o separador. Os zips
nacionais trazem um CSV por UF mais um `_BRASIL.csv` que repete todas as linhas
e é ignorado. O encoding (Latin-1 em 2026) é resolvido linha a linha: UTF-8
quando válido, senão Windows-1252. O cabeçalho
varia por eleição, por isso a leitura é sempre dinâmica e o cabeçalho completo é
registrado em `carga_metadado(tipo='cabecalho_csv')`.

Recursos esperados (padrão de URL no CDN):

- `…/odsele/votacao_secao/votacao_secao_{ano}_{UF}.zip` e `…_{ano}_BR.zip`
  → tabela `bruto_votacao_secao` (uma linha por votável/seção/cargo).
- `…/odsele/votacao_candidato_munzona/votacao_candidato_munzona_{ano}.zip`
  → `bruto_votacao_candidato_munzona`.
- `…/odsele/votacao_partido_munzona/votacao_partido_munzona_{ano}.zip`
  → `bruto_votacao_partido_munzona`.
- `…/odsele/detalhe_votacao_secao/detalhe_votacao_secao_{ano}.zip`
  → `bruto_detalhe_votacao_secao` (aptos/comparecimento/brancos/nulos por seção).
- `…/odsele/detalhe_votacao_munzona/detalhe_votacao_munzona_{ano}.zip`
  → `bruto_detalhe_votacao_munzona`.

Os relatórios e o histórico de totalização não são carregados.

Campos mapeados por tipo (com aliases aceitos pelo parser):

- votação por seção: `SG_UF`, `CD_MUNICIPIO`, `NM_MUNICIPIO`, `NR_ZONA`,
  `NR_SECAO`, `NR_TURNO`, `CD_CARGO`, `NR_VOTAVEL`, `NM_VOTAVEL`,
  `NR_PARTIDO`, `SG_PARTIDO`, `QT_VOTOS`, `SQ_CANDIDATO`;
- detalhes: `QT_APTOS`, `QT_COMPARECIMENTO`, `QT_ABSTENCOES`, `QT_BRANCOS`,
  `QT_NULOS`, `QT_ANULADOS`; por seção, também `NR_LOCAL_VOTACAO`,
  `NM_LOCAL_VOTACAO` e `DS_LOCAL_VOTACAO_ENDERECO`;
- candidato/munzona: `SQ_CANDIDATO`, `NR_CANDIDATO`, `NM_CANDIDATO`.

## 3. Camada BU (`boletim-de-urna`)

Zips `bweb_{turno}_{UF}_{timestamp}.zip` com um CSV de Boletim de Urna, com o mesmo dialeto de separador/encoding dos CSVs do Repositório.
O ingestor normaliza:

- `boletim_urna`: uma linha por (UF, município, zona, seção, turno), com
  identificação da urna, hash do BU quando presente e totais (aptos,
  comparecimento, brancos, nulos, anulados) quando existirem no arquivo;
- `bu_voto`: uma linha por votável/cargo do boletim.

A UF e o turno são extraídos do nome/URL do recurso; o cabeçalho é detectado
dinamicamente. Linhas sem chave obrigatória vão para `carga_rejeitado`
(motivo `linha-bweb-sem-chave`) sem interromper a carga.

## 4. Camada TRANSMITIDOS (logs das urnas)

Pacote por UF/turno (`bu_imgbu_logjez_rdv_vscmr_{ano}_{turno}t_{UF}.zip`; SP passa de
25 GB, em zip64). Cada seção tem cinco entradas, com o prefixo
`o{pleito:5}{uf}{municipio:5}{zona:4}{secao:4}`:

| Entrada | Conteúdo | Uso |
|---|---|---|
| `-log.jez` | zip com `logd.dat` (e, às vezes, `.jez` de antes de uma troca) | lido por Range e resumido em `urna_log` |
| `-bu.dat`, `-rdv.dat` | boletim e registro digital do voto, em ASN.1 | só a posição é gravada |
| `-imgbu.dat`, `-vota.vsc` | imagem do boletim e assinaturas | ignorados |

`logd.dat` é texto Latin-1 separado por TAB: data/hora, nível, serial da urna,
aplicativo, mensagem e hash. Cobre a urna desde a preparação, e o do 2º turno repete o
1º; por isso só entram eventos da data da votação (um dia de folga). Um atendimento vai
de `Identificador do eleitor digitado pelo mesário` até `O voto do eleitor foi computado`.

## 5. Camada CORRESPONDENCIA

CSVs por UF/turno, em um dataset por turno. Cada linha é preservada
integralmente em payload jsonb em `bruto_correspondencia` (correspondências
esperadas/efetivadas). Os logs do Gedai não são carregados.

Na efetivada, `TP_DIVERGENCIA = 'C'` indica urna (carga) diferente da esperada, e
`CD_ORIGEM_VOTO` diz de onde veio o voto: `U` urna da seção, `C` sistema de apuração,
`R`/`B` boletim recuperado.

## 6. Tabelas de controle

- `carga_arquivo`: um recurso por linha, com `estado`
  (`DESCOBERTO → BAIXANDO → BAIXADO → INGERIDO`, ou `ERRO`), bytes, checksum
  sha512 calculado, caminho local e classificação (camada/tipo/UF/turno);
- `carga_execucao`: execuções com ano, progresso e estado final
  (`CONCLUIDA`, `PARADA`, `CONCLUIDA_COM_ERROS`);
- `carga_checkpoint`: um por arquivo (retomada);
- `carga_metadado`: cabeçalhos CSV detectados e resumos de ingestão;
- `carga_rejeitado`: entradas/linhas rejeitadas com motivo e detalhe.

## 7. Variações esperadas entre eleições

O TSE alerta que layouts mudam por eleição (e publica um "leia-me" em cada
pacote). As defesas do pipeline são: detecção dinâmica de cabeçalho com
aliases, classificação de recursos por
padrões de URL/nome (não por posição) e registro de rejeitados com motivo
para inspeção posterior.
