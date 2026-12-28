package br.com.urna.service;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resumo do log de uma urna (logd.dat: colunas separadas por TAB com data/hora,
 * nivel, urna, aplicativo e mensagem).
 *
 * Mensagens podem trazer o titulo de eleitor do mesario; por isso toda
 * sequencia de digitos vira N antes de qualquer contagem.
 */
public final class ResumoLogUrna {

    public record Tipo(String app, String nivel, String mensagem) {
    }

    /** Alerta ou erro em uma faixa de 15 minutos do dia. */
    public record Evento(int faixa, Tipo tipo) {
    }

    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    // nivel, urna, aplicativo e mensagem; caractere de controle so aparece em trecho corrompido
    private static final Pattern COLUNAS =
            Pattern.compile("([A-Z]{1,20}) *\\t *(\\d{1,20}) *\\t *([A-Z]{1,20}) *\\t([^\\p{Cntrl}]*)(?:\\t|$)");
    /** Ha urnas com trechos binarios no meio do log: a linha e contada, sem copiar o conteudo. */
    static final Tipo LINHA_DANIFICADA = new Tipo("LOG", "DANIFICADO", "Linha fora do formato");
    private static final int MENSAGEM_MAXIMA = 200;
    private static final int FAIXAS_DO_DIA = 96;

    private String serial;
    private int habilitados;
    private int porBiometria;
    private int digitalNaoReconhecida;
    private int semTentarDigital;
    private int liberadosMesario;
    private int votos;
    private int tentativasDigital;
    private int dadoNaoConfere;
    private int jaVotou;
    private int suspensos;
    private int maiorSequenciaSemBiometria;
    private LocalDateTime primeiroVoto;
    private LocalDateTime ultimoVoto;
    private final int[] habilitadosPorFaixa = new int[FAIXAS_DO_DIA];
    private final int[] semBiometriaPorFaixa = new int[FAIXAS_DO_DIA];
    private final Map<Tipo, Integer> contagem = new HashMap<>();
    private final Map<Evento, Integer> eventos = new HashMap<>();

    private final List<Integer> duracoes = new ArrayList<>();
    private int sequencia;
    // eleitor em atendimento
    private boolean tentouDigital;
    private boolean reconhecido;
    private boolean liberadoPorMesario;
    private LocalDateTime habilitadoEm;

    private ResumoLogUrna() {
    }

    /**
     * O log acompanha a urna desde a preparacao, e o do segundo turno repete o
     * primeiro: so entram eventos do dia da votacao, com um dia de folga para o
     * fuso do exterior.
     */
    public static ResumoLogUrna ler(String log, LocalDate votacao) {
        ResumoLogUrna r = new ResumoLogUrna();
        Set<String> dias = Set.of(DIA.format(votacao.minusDays(1)), DIA.format(votacao),
                DIA.format(votacao.plusDays(1)));
        log.lines().filter(l -> l.length() > 20 && dias.contains(l.substring(0, 10))).forEach(linha -> {
            LocalDateTime em = dataHora(linha);
            // a data tem tamanho fixo: a linha se aproveita mesmo com o separador seguinte danificado
            Matcher m = COLUNAS.matcher(linha).region(20, linha.length());
            if (em == null || !m.lookingAt()) {
                r.contagem.merge(LINHA_DANIFICADA, 1, Integer::sum);
                return;
            }
            r.serial = m.group(2);
            r.evento(em, m.group(1), m.group(3), semIdentificadores(m.group(4).trim()));
        });
        return r;
    }

    /** dd/MM/aaaa HH:mm:ss, lido por posicao: sao milhares de linhas por urna. */
    private static LocalDateTime dataHora(String t) {
        try {
            return LocalDateTime.of(inteiro(t, 6, 10), inteiro(t, 3, 5), inteiro(t, 0, 2),
                    inteiro(t, 11, 13), inteiro(t, 14, 16), inteiro(t, 17, 19));
        } catch (NumberFormatException | IndexOutOfBoundsException | DateTimeException e) {
            return null;
        }
    }

    private static int inteiro(String t, int de, int ate) {
        return Integer.parseInt(t, de, ate, 10);
    }

    /** Troca codigos hexadecimais por X e toda sequencia de digitos por N. */
    static String semIdentificadores(String mensagem) {
        StringBuilder saida = new StringBuilder(mensagem.length());
        int i = 0;
        while (i < mensagem.length() && saida.length() < MENSAGEM_MAXIMA) {
            char c = mensagem.charAt(i);
            if (!Character.isLetterOrDigit(c)) {
                saida.append(c);
                i++;
                continue;
            }
            int fim = i;
            boolean digito = false;
            boolean letra = false;
            boolean hexadecimal = true;
            while (fim < mensagem.length() && Character.isLetterOrDigit(mensagem.charAt(fim))) {
                char d = mensagem.charAt(fim++);
                boolean numero = Character.isDigit(d);
                digito |= numero;
                letra |= !numero;
                hexadecimal &= numero || (d >= 'A' && d <= 'F');
            }
            if (!digito) {
                saida.append(mensagem, i, fim);
            } else if (letra && hexadecimal && fim - i >= 6) {
                saida.append('X');
            } else {
                for (int j = i; j < fim; j++) {
                    char d = mensagem.charAt(j);
                    if (!Character.isDigit(d)) {
                        saida.append(d);
                    } else if (j == i || !Character.isDigit(mensagem.charAt(j - 1))) {
                        saida.append('N');
                    }
                }
            }
            i = fim;
        }
        return saida.substring(0, Math.min(saida.length(), MENSAGEM_MAXIMA));
    }

    private void evento(LocalDateTime em, String nivel, String app, String mensagem) {
        boolean incomum = !"INFO".equals(nivel);
        if (incomum || "VOTA".equals(app)) {
            Tipo tipo = new Tipo(app, nivel, mensagem);
            contagem.merge(tipo, 1, Integer::sum);
            if (incomum) {
                eventos.merge(new Evento(faixa(em), tipo), 1, Integer::sum);
            }
        }
        if ("VOTA".equals(app)) {
            votacao(em, mensagem);
        }
    }

    private void votacao(LocalDateTime em, String mensagem) {
        switch (mensagem) {
            case "Identificador do eleitor digitado pelo mesário" -> novoEleitor();
            case "Tipo de habilitação do eleitor [biométrica]" -> reconhecido = true;
            case "Mesário N habilitou o eleitor" -> liberadoPorMesario = true;
            case "Eleitor foi habilitado" -> habilitar(em);
            case "O voto do eleitor foi computado" -> computarVoto(em);
            case "Dado digitado não confere", "Ano de nascimento digitado é diferente do cadastro" ->
                    dadoNaoConfere++;
            case "O eleitor identificado já votou" -> jaVotou++;
            case "Eleitor foi suspenso pelo mesário" -> suspensos++;
            default -> {
                if (mensagem.startsWith("Solicita digital. Tentativa")) {
                    tentouDigital = true;
                    tentativasDigital++;
                }
            }
        }
    }

    private void novoEleitor() {
        tentouDigital = false;
        reconhecido = false;
        liberadoPorMesario = false;
        habilitadoEm = null;
    }

    private void habilitar(LocalDateTime em) {
        habilitados++;
        habilitadosPorFaixa[faixa(em)]++;
        if (liberadoPorMesario) {
            liberadosMesario++;
        }
        if (reconhecido) {
            porBiometria++;
            sequencia = 0;
        } else {
            if (tentouDigital || liberadoPorMesario) {
                digitalNaoReconhecida++;
            } else {
                semTentarDigital++;
            }
            semBiometriaPorFaixa[faixa(em)]++;
            maiorSequenciaSemBiometria = Math.max(maiorSequenciaSemBiometria, ++sequencia);
        }
        habilitadoEm = em;
    }

    private void computarVoto(LocalDateTime em) {
        votos++;
        if (primeiroVoto == null) {
            primeiroVoto = em;
        }
        ultimoVoto = em;
        if (habilitadoEm != null) {
            duracoes.add((int) ChronoUnit.SECONDS.between(habilitadoEm, em));
            habilitadoEm = null;
        }
    }

    private static int faixa(LocalDateTime em) {
        return em.getHour() * 4 + em.getMinute() / 15;
    }

    public Integer duracaoMinima() {
        return duracoes.isEmpty() ? null : Collections.min(duracoes);
    }

    public Integer duracaoMediana() {
        return duracoes.isEmpty() ? null
                : duracoes.stream().sorted().skip(duracoes.size() / 2).findFirst().orElseThrow();
    }

    /** Primeira e ultima faixa com eleitor habilitado; null se ninguem foi. */
    public int[] limitesFaixas() {
        int primeira = -1;
        int ultima = -1;
        for (int i = 0; i < FAIXAS_DO_DIA; i++) {
            if (habilitadosPorFaixa[i] > 0) {
                primeira = primeira < 0 ? i : primeira;
                ultima = i;
            }
        }
        return primeira < 0 ? null : new int[] {primeira, ultima};
    }

    public String serial() {
        return serial;
    }

    public int habilitados() {
        return habilitados;
    }

    public int porBiometria() {
        return porBiometria;
    }

    public int digitalNaoReconhecida() {
        return digitalNaoReconhecida;
    }

    public int semTentarDigital() {
        return semTentarDigital;
    }

    public int liberadosMesario() {
        return liberadosMesario;
    }

    public int votos() {
        return votos;
    }

    public int tentativasDigital() {
        return tentativasDigital;
    }

    public int dadoNaoConfere() {
        return dadoNaoConfere;
    }

    public int jaVotou() {
        return jaVotou;
    }

    public int suspensos() {
        return suspensos;
    }

    public int maiorSequenciaSemBiometria() {
        return maiorSequenciaSemBiometria;
    }

    public LocalDateTime primeiroVoto() {
        return primeiroVoto;
    }

    public LocalDateTime ultimoVoto() {
        return ultimoVoto;
    }

    public int[] habilitadosPorFaixa() {
        return habilitadosPorFaixa;
    }

    public int[] semBiometriaPorFaixa() {
        return semBiometriaPorFaixa;
    }

    public Map<Tipo, Integer> contagem() {
        return contagem;
    }

    public Map<Evento, Integer> eventos() {
        return eventos;
    }
}
