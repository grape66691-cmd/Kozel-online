package com.kozel.app;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * ИИ для правил с произвольным числом карт в заходе.
 *
 * easy   — случайное легальное действие;
 * normal — эвристика: дешёвый заход, разумное битьё, сброс
 *          дешёвых карт или подмазка партнёру;
 * hard   — пока использует ту же эвристику, что и normal.
 */
public final class AI {
    public static final String[] LEVELS = {"easy", "normal", "hard"};
    public static final String[] LEVEL_LABELS = {"Новичок", "Обычный", "Сильный"};
    public static final String DEFAULT_LEVEL = "normal";

    private AI() {}

    public static String normalizeLevel(String level) {
        if (level != null) {
            for (String candidate : LEVELS) {
                if (candidate.equals(level)) return candidate;
            }
        }
        return DEFAULT_LEVEL;
    }

    private static int cardExpense(String card, GameEngine.Round round) {
        if (GameEngine.isTrump(card, round)) {
            return 100 + GameEngine.rankPower(card) * 3;
        }
        return GameEngine.rankPower(card) * 2;
    }

    private static boolean hasBigTrump(List<String> cards, GameEngine.Round round) {
        for (String card : cards) {
            if (GameEngine.isTrump(card, round) && GameEngine.rankPower(card) >= 6) return true;
        }
        return false;
    }

    private static boolean containsTrump(List<String> cards, GameEngine.Round round) {
        for (String card : cards) if (GameEngine.isTrump(card, round)) return true;
        return false;
    }

    private static int cardsPoints(List<String> cards) {
        int p = 0;
        for (String card : cards) p += GameEngine.cardPoints(card);
        return p;
    }

    private static int trickPoints(GameEngine.Round round) {
        int points = 0;
        for (GameEngine.TrickPlay play : round.trickPlays) {
            for (String card : play.cards) points += GameEngine.cardPoints(card);
        }
        return points;
    }

    private static int actionExpense(GameEngine.Action action, GameEngine.Round round) {
        int sum = 0;
        for (String card : action.cards) sum += cardExpense(card, round);
        return sum;
    }

    /** Случайное легальное действие. */
    public static GameEngine.Action randomAction(GameEngine.Round round, int seat, Random rng) {
        List<GameEngine.Action> legal = GameEngine.legalActions(round, seat);
        if (legal.isEmpty()) throw new IllegalStateException("Нет легальных ходов");
        return legal.get(rng.nextInt(legal.size()));
    }

    private static GameEngine.Action chooseLead(
        GameEngine.Round round, int seat, List<GameEngine.Action> leads
    ) {
        List<String> hand = round.hands.get(seat);

        boolean allTrumps = hand.size() == 4;
        for (String card : hand) {
            if (!GameEngine.isTrump(card, round)) {
                allTrumps = false;
                break;
            }
        }
        if (allTrumps) {
            for (GameEngine.Action a : leads) {
                if (a.cards.size() == 4) return a;
            }
        }

        // Несколько дешёвых некозырных карт одной масти — хороший заход.
        GameEngine.Action multi = null;
        int multiSize = 0;
        for (GameEngine.Action a : leads) {
            if (a.cards.size() < 2) continue;
            boolean cheap = true;
            for (String card : a.cards) {
                if (GameEngine.isTrump(card, round) || GameEngine.cardPoints(card) > 0) {
                    cheap = false;
                    break;
                }
            }
            if (cheap && a.cards.size() > multiSize) {
                multi = a;
                multiSize = a.cards.size();
            }
        }
        if (multi != null) return multi;

        GameEngine.Action best = null;
        int bestCost = Integer.MAX_VALUE;
        for (GameEngine.Action a : leads) {
            if (a.cards.size() != 1) continue;
            String card = a.cards.get(0);
            int cost = (GameEngine.isTrump(card, round) ? 200 : 0)
                + GameEngine.cardPoints(card) * 5
                + GameEngine.rankPower(card);
            if (cost < bestCost) {
                bestCost = cost;
                best = a;
            }
        }
        if (best == null) return leads.get(0);
        return best;
    }

    private static GameEngine.Action chooseDiscardMin(
        GameEngine.Round round, List<GameEngine.Action> discards
    ) {
        GameEngine.Action best = null;
        int bestCost = Integer.MAX_VALUE;
        for (GameEngine.Action a : discards) {
            int cost = 0;
            for (String card : a.cards) {
                cost += GameEngine.cardPoints(card) * 100
                    + (GameEngine.isTrump(card, round) ? 50 : 0)
                    + GameEngine.rankPower(card);
            }
            if (cost < bestCost) {
                bestCost = cost;
                best = a;
            }
        }
        return best;
    }

    private static GameEngine.Action chooseDiscardFeed(
        GameEngine.Round round, List<GameEngine.Action> discards
    ) {
        GameEngine.Action best = null;
        int bestPoints = -1;
        for (GameEngine.Action a : discards) {
            int points = cardsPoints(a.cards);
            if (points > bestPoints) {
                bestPoints = points;
                best = a;
            }
        }
        return best;
    }

    private static GameEngine.Action normalAction(
        GameEngine.Round round, int seat, List<GameEngine.Action> legal
    ) {
        if (!round.trickActive) {
            List<GameEngine.Action> leads = new ArrayList<>();
            for (GameEngine.Action a : legal) if (a.type == GameEngine.LEAD) leads.add(a);
            return chooseLead(round, seat, leads);
        }

        List<GameEngine.Action> beats = new ArrayList<>();
        List<GameEngine.Action> discards = new ArrayList<>();
        for (GameEngine.Action a : legal) {
            if (a.type == GameEngine.BEAT) beats.add(a);
            if (a.type == GameEngine.DISCARD) discards.add(a);
        }

        boolean ffa = round.mode == GameEngine.MODE_FFA;
        int partner = (seat + 2) % 4;
        boolean partnerBest = !ffa && round.currentBestSeat == partner;

        if (partnerBest) {
            GameEngine.Action feed = chooseDiscardFeed(round, discards);
            if (feed != null) return feed;
        }

        GameEngine.Action bestBeat = null;
        int bestBeatCost = Integer.MAX_VALUE;
        for (GameEngine.Action a : beats) {
            int cost = actionExpense(a, round);
            if (cost < bestBeatCost) {
                bestBeatCost = cost;
                bestBeat = a;
            }
        }

        if (bestBeat != null) {
            boolean usesTrump = containsTrump(bestBeat.cards, round);
            boolean bigTrump = hasBigTrump(bestBeat.cards, round);
            int points = trickPoints(round);
            boolean worth;
            if (!usesTrump) {
                worth = true;
            } else if (points >= 10) {
                worth = true;
            } else if (!bigTrump && points >= 5) {
                worth = true;
            } else {
                worth = false;
            }
            if (worth) return bestBeat;
        }

        GameEngine.Action discard = chooseDiscardMin(round, discards);
        if (discard != null) return discard;
        // Если сброса почему-то нет, возвращаем любой легальный ход.
        return legal.get(0);
    }

    /**
     * Обычный ход ИИ (не особый «4 козыря»). round.turnSeat должен быть seat.
     */
    public static GameEngine.Action chooseAction(
        GameEngine.Round round, int seat, String level, Random rng
    ) {
        List<GameEngine.Action> legal = GameEngine.legalActions(round, seat);
        if (legal.isEmpty()) throw new IllegalStateException("Нет легальных ходов");
        String lvl = normalizeLevel(level);
        if (lvl.equals("easy")) {
            return legal.get(rng.nextInt(legal.size()));
        }
        // hard пока использует ту же эвристику; задел на будущее усиление.
        return normalAction(round, seat, legal);
    }

    public static GameEngine.Action chooseAction(
        GameEngine.Round round, int seat, String level
    ) {
        return chooseAction(round, seat, level, new Random());
    }

    /** Стоит ли объявить особый ход «4 козыря». */
    public static boolean wantsSpecial(
        GameEngine.Round round, int seat, String level, Random rng
    ) {
        if (GameEngine.specialAction(round, seat) == null) return false;
        String lvl = normalizeLevel(level);
        if (lvl.equals("easy")) return rng.nextBoolean();
        return true;
    }
}
