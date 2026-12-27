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
| `resultados-{ano}-arquivos-transmitidos-para-totalizacao` | TRANSMITIDOS | Pacotes transmitidos contendo BU, LOG, RDV e VOTA (situação "Totalizado") | 56 |
| `resultados-{ano}-logs-do-sistema-de-preparacao-das-urnas-eletronicas-gedai` | GEDAI | Logs do Gedai por UF/turno | por ano |
| `resultados-{ano}-correspondencias-esperadas-e-efetivadas-{turno}` | CORRESPONDENCIA | Correspondências esperadas/efetivadas por UF | por turno |

Cada dataset também publica checksums `.sha512` junto aos zips; o downloader
verifica o checksum quando o arquivo correspondente existe.

## 2. Camada CSV (dataset `resultados-{ano}`)

Zips com um CSV (ou um CSV por município) usando **ponto e vírgula** como
separador, com aspas duplas para valores que contêm o separador. Encoding pode
variar entre UTF-8 e Latin-1; o ingestor detecta por amostra/BOM. O cabeçalho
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
- `…/odsele/relatorio_resultado_totalizacao/Relatorio_Resultado_Totalizacao_{ano}_{UF}.zip`
  → `bruto_relatorio_totalizacao` (linha inteira preservada em `payload` jsonb).
- `…/eleicoes{ano}/historicototalizacao/Historico_Totalizacao_Presidente_BR_{1T|2T}_{ano}.zip`
  → `bruto_historico_totalizacao` (turno extraído do padrão `_1T_`/`_2T_`).

Campos mapeados por tipo (com aliases aceitos pelo parser):

- votação por seção: `SG_UF`, `CD_MUNICIPIO`, `NM_MUNICIPIO`, `NR_ZONA`,
  `NR_SECAO`, `NR_TURNO`, `CD_CARGO`, `NR_VOTAVEL`, `NM_VOTAVEL`,
  `NR_PARTIDO`, `SG_PARTIDO`, `QT_VOTOS`;
- detalhes: `QT_APTOS`, `QT_COMPARECIMENTO`, `QT_ABSTENCOES`, `QT_BRANCOS`,
  `QT_NULOS`, `QT_ANULADOS`;
- candidato/munzona: `SQ_CANDIDATO`, `NR_CANDIDATO`, `NM_CANDIDATO`.

Cada linha carrega ainda o registro original completo em `payload` (jsonb),
permitindo reprocessamento de colunas desconhecidas sem reingestão.

## 3. Camada BU (`boletim-de-urna`)

Zips `bweb_{turno}_{UF}_{timestamp}.zip` contendo CSVs de Boletim de Urna por
município, com o mesmo dialeto de separador/encoding dos CSVs do Repositório.
O ingestor normaliza:

- `boletim_urna`: uma linha por (UF, município, zona, seção, turno), com
  identificação da urna, hash do BU quando presente e totais (aptos,
  comparecimento, brancos, nulos, anulados) quando existirem no arquivo;
- `bu_voto`: uma linha por votável/cargo do boletim.

A UF e o turno são extraídos do nome/URL do recurso; o cabeçalho é detectado
dinamicamente. Linhas sem chave obrigatória vão para `carga_rejeitado`
(motivo `linha-bweb-sem-chave`) sem interromper a carga.

## 4. Camada TRANSMITIDOS (BU/LOG/RDV/VOTA)

Pacote por UF/turno com os arquivos transmitidos para totalização. O conteúdo
varia de formato entre eleições (JSON dominante). O roteador de entradas
encaminha cada arquivo pelo nome:

- entradas contendo `bu` e terminando em `.json` → parser BU defensivo. A
  estrutura interna muda entre eleições; quando não reconhecida, o arquivo é
  registrado em `carga_rejeitado` (`bu-json-estrutura-nao-mapeada`) com as
  chaves de topo para inspeção. A cobertura completa do BU vem da camada
  `bweb`, que é tabular e completa;
- entradas contendo `log` → parser de eventos: objetos com campo de data/hora e
  campo descritivo geram linhas em `urna_log_evento` e o resumo por urna em
  `urna_log_resumo` (total de eventos, total de erros por menção a "erro");
- entradas contendo `rdv` ou `vota` → extração **somente de métricas
  agregadas** por urna/cargo em `rdv_metrica_urna`: total de votos, primeiro e
  último voto, duração, histograma de intervalos entre votos (0-1s, 1-3s,
  3-10s, 10s+) e votos por minuto. O bruto nunca é retido por padrão.

## 5. Camadas GEDAI e CORRESPONDENCIA

CSVs por UF/turno. Cada linha é preservada integralmente em payload jsonb:

- `bruto_gedai_log` (logs de preparação das urnas);
- `bruto_correspondencia` (correspondências esperadas/efetivadas).

As rotinas de análise examinam esses payloads por padrões textuais (por
exemplo, correspondências não efetivadas).

## 6. Tabelas de controle

- `carga_arquivo`: um recurso por linha, com `estado`
  (`DESCOBERTO → BAIXANDO → BAIXADO → INGERIDO`, ou `ERRO`), bytes, checksum
  sha512 calculado, caminho local e classificação (camada/tipo/UF/turno);
- `carga_execucao`: execuções com camadas/UFs/turnos, progresso e estado final
  (`CONCLUIDA`, `PARADA`, `CONCLUIDA_COM_ERROS`);
- `carga_checkpoint`: um por arquivo (retomada);
- `carga_metadado`: cabeçalhos CSV detectados e resumos de ingestão;
- `carga_rejeitado`: entradas/linhas rejeitadas com motivo e detalhe.

## 7. Variações esperadas entre eleições

O TSE alerta que layouts mudam por eleição (e publica um "leia-me" em cada
pacote). As defesas do pipeline são: detecção dinâmica de cabeçalho com
aliases, payload jsonb com a linha original, classificação de recursos por
padrões de URL/nome (não por posição) e registro de rejeitados com motivo
para inspeção posterior.
