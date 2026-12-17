package com.kozel.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Авторитетный движок правил «Козла».
 *
 * Колода 32 карты (7–A), четыре игрока, по четыре карты на руках.
 * Козырь — случайная масть на каждый кон. Взятка начинается с одной или
 * нескольких карт одной масти. Следующие игроки кладут столько же карт:
 * либо бьют (старшие карты той же масти или козыри), либо сбрасывают
 * столько же любых карт. Взятку берёт последний, кто отбил.
 * После взятки каждый добирает одну карту из колоды.
 *
 * Особый ход: если на руках ровно 4 козырные карты, игрок может объявить
 * «4 козыря» вне очереди — текущая взятка отменяется (карты возвращаются),
 * и он заходит всеми четырьмя козырями.
 */
public final class GameEngine {
    public static final String[] SUITS = {"c", "s", "h", "d"};
    public static final String[] RANKS = {"7", "8", "9", "J", "Q", "K", "10", "A"};
    public static final int TOTAL_POINTS = 120;
    public static final int TARGET_PENALTY = 12;
    public static final int MODE_TEAM = 0;
    public static final int MODE_FFA = 1;

    public static final int LEAD = 0;
    public static final int BEAT = 1;
    public static final int DISCARD = 2;
    public static final int SPECIAL = 3;

    private static final Map<String, Integer> RANK_POWER = new HashMap<>();
    private static final Map<String, Integer> POINTS = new HashMap<>();
    private static final Map<String, Integer> SUIT_INDEX = new HashMap<>();

    static {
        String[] order = {"7", "8", "9", "J", "Q", "K", "10", "A"};
        for (int i = 0; i < order.length; i++) RANK_POWER.put(order[i], i + 1);
        for (String rank : RANKS) POINTS.put(rank, 0);
        POINTS.put("J", 2);
        POINTS.put("Q", 3);
        POINTS.put("K", 4);
        POINTS.put("10", 10);
        POINTS.put("A", 11);
        for (int i = 0; i < SUITS.length; i++) SUIT_INDEX.put(SUITS[i], i);
    }

    private GameEngine() {}

    public static String rankOf(String card) {
        return card.substring(0, card.length() - 1);
    }

    public static String suitOf(String card) {
        return card.substring(card.length() - 1);
    }

    public static boolean isTrump(String card, String trumpSuit) {
        return suitOf(card).equals(trumpSuit);
    }

    public static boolean isTrump(String card, Round round) {
        return isTrump(card, round.trumpSuit);
    }

    public static boolean isRed(String card) {
        String suit = suitOf(card);
        return suit.equals("h") || suit.equals("d");
    }

    public static int cardPoints(String card) {
        Integer value = POINTS.get(rankOf(card));
        return value == null ? 0 : value;
    }

    /** Старшинство внутри масти: 7 < 8 < 9 < J < Q < K < 10 < A. */
    public static int rankPower(String card) {
        Integer value = RANK_POWER.get(rankOf(card));
        return value == null ? 0 : value;
    }

    public static List<String> fullDeck() {
        List<String> deck = new ArrayList<>(32);
        for (String suit : SUITS) {
            for (String rank : RANKS) deck.add(rank + suit);
        }
        return deck;
    }

    public static void shuffle(List<String> cards, Random rng) {
        for (int i = cards.size() - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            Collections.swap(cards, i, j);
        }
    }

    public static final class TrickPlay {
        public final int seat;
        public final List<String> cards;
        public final boolean beat;
        public final boolean special;

        public TrickPlay(int seat, List<String> cards, boolean beat, boolean special) {
            this.seat = seat;
            this.cards = new ArrayList<>(cards);
            this.beat = beat;
            this.special = special;
        }
    }

    public static final class Action {
        public final int type;
        public final List<String> cards;

        public Action(int type, List<String> cards) {
            this.type = type;
            this.cards = new ArrayList<>(cards);
        }
    }

    public static final class Round {
        public List<List<String>> hands = new ArrayList<>();
        public List<String> deck = new ArrayList<>();
        public List<String> played = new ArrayList<>();
        public List<TrickPlay> trickPlays = new ArrayList<>();
        public int trickSize;
        public int trickLeader = -1;
        public int currentBestSeat = -1;
        public List<String> currentBestCards = new ArrayList<>();
        public String currentBestSuit;
        public boolean specialUsedThisTrick;
        public boolean trickActive;
        public int mode = MODE_TEAM;
        public String trumpSuit = "c";
        public int turnSeat;
        public int dealerSeat;
        public int[] playerPoints = new int[]{0, 0, 0, 0};
        public int trickNumber;

        public Round() {
            for (int i = 0; i < 4; i++) hands.add(new ArrayList<String>());
        }
    }

    public static final class ActionResult {
        public boolean trickComplete;
        public int winnerSeat = -1;
        public int points;
        public boolean roundOver;
    }

    public static final class RoundResult {
        public int mode;
        public int[] seatPoints;
        public int[] teamPoints;
        public int winnerTeam = -1;
        public int[] roundWinners = new int[0];
        public boolean tie;
        public int[] penaltyAdded = new int[4];
        public int[] penalties = new int[4];
        public boolean gameOver;
        public int gameWinnerTeam = -1;
        public int[] gameWinnerSeats = new int[0];
        public int[] gameLoserSeats = new int[0];
    }

    /** Новая раздача: по четыре карты, случайная козырная масть. */
    public static Round createRound(int dealerSeat, int mode, Random rng) {
        List<String> deck = fullDeck();
        shuffle(deck, rng);
        Round round = new Round();
        for (int i = 0; i < 16; i++) {
            round.hands.get(i % 4).add(deck.remove(deck.size() - 1));
        }
        round.deck = deck;
        round.trumpSuit = SUITS[rng.nextInt(SUITS.length)];
        round.mode = mode;
        round.turnSeat = dealerSeat;
        round.dealerSeat = dealerSeat;
        round.playerPoints = new int[]{0, 0, 0, 0};
        round.trickNumber = 0;
        return round;
    }

    public static Round createRound(int dealerSeat, Random rng) {
        return createRound(dealerSeat, MODE_TEAM, rng);
    }

    public static int[] teamPoints(int[] playerPoints) {
        return new int[]{
            playerPoints[0] + playerPoints[2],
            playerPoints[1] + playerPoints[3]
        };
    }

    public static List<String> sortHand(List<String> cards, String trumpSuit) {
        List<String> sorted = new ArrayList<>(cards);
        Collections.sort(sorted, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                boolean ta = isTrump(a, trumpSuit);
                boolean tb = isTrump(b, trumpSuit);
                if (ta != tb) return ta ? -1 : 1;
                if (ta) return Integer.compare(rankPower(b), rankPower(a));
                int sa = SUIT_INDEX.get(suitOf(a));
                int sb = SUIT_INDEX.get(suitOf(b));
                if (sa != sb) return Integer.compare(sa, sb);
                return Integer.compare(rankPower(b), rankPower(a));
            }
        });
        return sorted;
    }

    public static List<String> sortHand(List<String> cards, Round round) {
        return sortHand(cards, round.trumpSuit);
    }

    private static boolean allSameSuit(List<String> cards) {
        if (cards.isEmpty()) return false;
        String suit = suitOf(cards.get(0));
        for (String card : cards) {
            if (!suitOf(card).equals(suit)) return false;
        }
        return true;
    }

    private static boolean allSameSuitInHand(List<String> hand, List<String> cards) {
        Set<String> set = new HashSet<>(hand);
        Set<String> seen = new HashSet<>();
        for (String card : cards) {
            if (!set.contains(card)) return false;
            if (!seen.add(card)) return false;
        }
        return allSameSuit(cards);
    }

    /** Все карты набора должны буть в руке, без повторов. */
    private static boolean cardsInHand(List<String> hand, List<String> cards) {
        Set<String> set = new HashSet<>(hand);
        Set<String> seen = new HashSet<>();
        for (String card : cards) {
            if (!set.contains(card)) return false;
            if (!seen.add(card)) return false;
        }
        return true;
    }

    private static boolean comboHigher(List<String> candidate, List<String> current) {
        List<String> a = new ArrayList<>(candidate);
        List<String> b = new ArrayList<>(current);
        Collections.sort(a, new Comparator<String>() {
            @Override
            public int compare(String x, String y) {
                return Integer.compare(rankPower(x), rankPower(y));
            }
        });
        Collections.sort(b, new Comparator<String>() {
            @Override
            public int compare(String x, String y) {
                return Integer.compare(rankPower(x), rankPower(y));
            }
        });
        for (int i = 0; i < a.size(); i++) {
            if (rankPower(a.get(i)) <= rankPower(b.get(i))) return false;
        }
        return true;
    }

    /**
     * Бьёт ли набор candidate текущий лучший набор current.
     * Наборы должны быть одной длины; candidate — карты одной масти.
     * Козыри бьют любую некозырную масть; при равных мастях сравниваются
     * отсортированные по старшинству карты.
     */
    public static boolean beatsCombo(
        List<String> candidate,
        List<String> current,
        String currentSuit,
        String trumpSuit,
        int trickSize
    ) {
        if (candidate == null || current == null) return false;
        if (candidate.size() != current.size() || candidate.size() != trickSize) return false;
        if (!allSameSuit(candidate)) return false;
        String candSuit = suitOf(candidate.get(0));

        if (candSuit.equals(trumpSuit)) {
            if (!currentSuit.equals(trumpSuit)) return true;
            return comboHigher(candidate, current);
        }
        if (currentSuit.equals(trumpSuit)) return false;
        if (!candSuit.equals(currentSuit)) return false;
        return comboHigher(candidate, current);
    }

    /**
     * Легальные обычные действия игрока в его ход. Особый ход
     * «4 козыря» сюда не входит — для него есть specialAction().
     */
    public static List<Action> legalActions(Round round, int seat) {
        List<Action> result = new ArrayList<>();
        List<String> hand = round.hands.get(seat);
        if (hand == null || hand.isEmpty()) return result;

        if (!round.trickActive) {
            int n = hand.size();
            int limit = 1 << n;
            for (int mask = 1; mask < limit; mask++) {
                List<String> cards = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    if ((mask & (1 << i)) != 0) cards.add(hand.get(i));
                }
                if (allSameSuit(cards)) result.add(new Action(LEAD, cards));
            }
            return result;
        }

        int need = round.trickSize;
        int n = hand.size();
        if (need <= 0 || need > n) return result;

        for (int mask = 0; mask < (1 << n); mask++) {
            if (Integer.bitCount(mask) != need) continue;
            List<String> cards = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                if ((mask & (1 << i)) != 0) cards.add(hand.get(i));
            }
            if (allSameSuit(cards)
                && beatsCombo(cards, round.currentBestCards, round.currentBestSuit,
                    round.trumpSuit, round.trickSize)) {
                result.add(new Action(BEAT, cards));
            }
            result.add(new Action(DISCARD, cards));
        }
        return result;
    }

    /** Особый ход: 4 козыря на руках, объявление вне очереди. */
    public static Action specialAction(Round round, int seat) {
        if (round.specialUsedThisTrick) return null;
        List<String> hand = round.hands.get(seat);
        if (hand.size() != 4) return null;
        for (String card : hand) {
            if (!isTrump(card, round.trumpSuit)) return null;
        }
        return new Action(SPECIAL, hand);
    }

    private static void returnTrickToHands(Round round) {
        for (TrickPlay play : round.trickPlays) {
            for (String card : play.cards) {
                round.hands.get(play.seat).add(card);
                round.played.remove(card);
            }
        }
        round.trickPlays.clear();
        round.trickSize = 0;
        round.trickLeader = -1;
        round.currentBestSeat = -1;
        round.currentBestCards.clear();
        round.currentBestSuit = null;
        round.trickActive = false;
    }

    private static int resolveTrick(Round round, ActionResult result) {
        int winner = round.currentBestSeat;
        int points = 0;
        for (TrickPlay play : round.trickPlays) {
            for (String card : play.cards) points += cardPoints(card);
        }
        round.playerPoints[winner] += points;
        round.trickNumber++;
        round.trickPlays.clear();
        round.trickSize = 0;
        round.trickLeader = -1;
        round.currentBestSeat = -1;
        round.currentBestCards.clear();
        round.currentBestSuit = null;
        round.trickActive = false;
        round.specialUsedThisTrick = false;

        if (!round.deck.isEmpty()) {
            for (int i = 0; i < 4; i++) {
                if (round.deck.isEmpty()) break;
                int s = (winner + i) % 4;
                round.hands.get(s).add(round.deck.remove(round.deck.size() - 1));
            }
        }

        boolean handsEmpty = true;
        for (List<String> hand : round.hands) {
            if (!hand.isEmpty()) {
                handsEmpty = false;
                break;
            }
        }

        result.trickComplete = true;
        result.winnerSeat = winner;
        result.points = points;
        if (handsEmpty) {
            round.turnSeat = -1;
            result.roundOver = true;
        } else {
            round.turnSeat = winner;
        }
        return winner;
    }

    private static void addPlay(
        Round round, int seat, List<String> cards, boolean beat, boolean special
    ) {
        List<String> hand = round.hands.get(seat);
        for (String card : cards) {
            hand.remove(card);
            round.played.add(card);
        }
        round.trickPlays.add(new TrickPlay(seat, cards, beat, special));
        if (beat) {
            round.currentBestSeat = seat;
            round.currentBestCards = new ArrayList<>(cards);
            round.currentBestSuit = suitOf(cards.get(0));
        }
    }

    /**
     * Применить обычное действие или особый ход. Мутирует round.
     * Для обычных действий требуется, чтобы был ход этого игрока.
     */
    public static ActionResult applyAction(Round round, int seat, Action action) {
        if (round == null) throw new IllegalArgumentException("Нет активного кона");
        if (action == null) throw new IllegalArgumentException("Нет действия");
        ActionResult result = new ActionResult();

        if (action.type == SPECIAL) {
            Action expected = specialAction(round, seat);
            if (expected == null) throw new IllegalArgumentException("Такой особый ход недоступен");
            boolean wasActive = round.trickActive;
            if (wasActive) returnTrickToHands(round);
            round.specialUsedThisTrick = true;

            List<String> cards = new ArrayList<>(expected.cards);
            addPlay(round, seat, cards, true, true);
            round.trickActive = true;
            round.trickSize = cards.size();
            round.trickLeader = seat;
            round.turnSeat = (seat + 1) % 4;
            result.trickComplete = false;
            return result;
        }

        if (round.turnSeat != seat) throw new IllegalArgumentException("Сейчас не ваш ход");
        List<String> hand = round.hands.get(seat);
        List<String> cards = action.cards;
        if (cards == null || cards.isEmpty()) throw new IllegalArgumentException("Нет карт для хода");
        if (!cardsInHand(hand, cards)) throw new IllegalArgumentException("Карт нет на руке");

        if (action.type == LEAD) {
            if (round.trickActive) throw new IllegalArgumentException("Взятка уже начата");
            if (!allSameSuit(cards)) throw new IllegalArgumentException("Ход — картами одной масти");
            addPlay(round, seat, cards, true, false);
            round.trickActive = true;
            round.trickSize = cards.size();
            round.trickLeader = seat;
            round.turnSeat = (seat + 1) % 4;
            result.trickComplete = false;
            return result;
        }

        if (action.type == BEAT) {
            if (!round.trickActive) throw new IllegalArgumentException("Нет взятки для ответа");
            if (cards.size() != round.trickSize) throw new IllegalArgumentException("Нужно положить столько же карт");
            if (!allSameSuit(cards)) throw new IllegalArgumentException("Бить нужно одной мастью");
            if (!beatsCombo(cards, round.currentBestCards, round.currentBestSuit,
                round.trumpSuit, round.trickSize)) {
                throw new IllegalArgumentException("Эти карты не бьют взятку");
            }
            addPlay(round, seat, cards, true, false);
            round.turnSeat = (seat + 1) % 4;
        } else if (action.type == DISCARD) {
            if (!round.trickActive) throw new IllegalArgumentException("Нет взятки для сброса");
            if (cards.size() != round.trickSize) throw new IllegalArgumentException("Нужно сбросить столько же карт");
            addPlay(round, seat, cards, false, false);
            round.turnSeat = (seat + 1) % 4;
        } else {
            throw new IllegalArgumentException("Неизвестное действие");
        }

        if (round.trickPlays.size() >= 4) {
            resolveTrick(round, result);
        }
        return result;
    }

    /** Подсчёт итогов кона (без изменений по сравнению с прежней версией). */
    public static RoundResult roundResult(Round round, int[] penalties, int target) {
        RoundResult result = new RoundResult();
        result.mode = round.mode;
        result.seatPoints = Arrays.copyOf(round.playerPoints, 4);
        result.teamPoints = teamPoints(round.playerPoints);

        int[] added = new int[4];
        int[] newPenalties = new int[]{penalties[0], penalties[1], penalties[2], penalties[3]};

        if (round.mode == MODE_TEAM) {
            int p0 = result.teamPoints[0];
            int p1 = result.teamPoints[1];
            if (p0 > p1) result.winnerTeam = 0;
            else if (p1 > p0) result.winnerTeam = 1;
            else result.tie = true;

            if (result.winnerTeam != -1) {
                int loserTeam = 1 - result.winnerTeam;
                added[loserTeam] += 2;
                added[loserTeam + 2] += 2;
                result.roundWinners = new int[]{result.winnerTeam, result.winnerTeam + 2};
            }

            for (int s = 0; s < 4; s++) newPenalties[s] += added[s];

            if (newPenalties[0] >= target) {
                result.gameOver = true;
                result.gameWinnerTeam = 1;
                result.gameWinnerSeats = new int[]{1, 3};
                result.gameLoserSeats = new int[]{0, 2};
            } else if (newPenalties[1] >= target) {
                result.gameOver = true;
                result.gameWinnerTeam = 0;
                result.gameWinnerSeats = new int[]{0, 2};
                result.gameLoserSeats = new int[]{1, 3};
            }
        } else {
            int max = Integer.MIN_VALUE;
            int min = Integer.MAX_VALUE;
            for (int p : result.seatPoints) {
                if (p > max) max = p;
                if (p < min) min = p;
            }

            if (max == min) {
                result.tie = true;
                result.roundWinners = new int[]{0, 1, 2, 3};
            } else {
                List<Integer> winners = new ArrayList<>();
                for (int s = 0; s < 4; s++) if (result.seatPoints[s] == max) winners.add(s);
                result.roundWinners = toSeatArray(winners);
                for (int s = 0; s < 4; s++) if (result.seatPoints[s] == min) added[s] = 2;
            }

            for (int s = 0; s < 4; s++) newPenalties[s] += added[s];

            boolean anyKnockedOut = false;
            for (int s = 0; s < 4; s++) {
                if (newPenalties[s] >= target) anyKnockedOut = true;
            }

            if (anyKnockedOut) {
                result.gameOver = true;
                List<Integer> losers = new ArrayList<>();
                int best = Integer.MAX_VALUE;
                for (int s = 0; s < 4; s++) {
                    if (newPenalties[s] >= target) losers.add(s);
                    else if (newPenalties[s] < best) best = newPenalties[s];
                }
                result.gameLoserSeats = toSeatArray(losers);

                List<Integer> matchWinners = new ArrayList<>();
                if (best != Integer.MAX_VALUE) {
                    for (int s = 0; s < 4; s++) {
                        if (newPenalties[s] < target && newPenalties[s] == best) matchWinners.add(s);
                    }
                }
                result.gameWinnerSeats = toSeatArray(matchWinners);
            }
        }

        result.penaltyAdded = added;
        result.penalties = newPenalties;
        return result;
    }

    private static int[] toSeatArray(List<Integer> seats) {
        int[] result = new int[seats.size()];
        for (int i = 0; i < seats.size(); i++) result[i] = seats.get(i);
        return result;
    }
}
