package com.kozel.server;

import com.kozel.app.AI;
import com.kozel.app.GameEngine;
import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Сервер комнат для «Козла» с HTTP-синхронизацией.
 * Правила и ИИ берутся из того же движка, что и в нативном приложении.
 */
public final class GameServer {
    private static final String[] BOT_NAMES = {
        "ИИ Гоша", "ИИ Люся", "ИИ Федя", "ИИ Зина", "ИИ Борис", "ИИ Клава"
    };
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int AI_DELAY_MS = 800;
    private static final int NEXT_ROUND_DELAY_MS = 5000;
    private static final int TARGET = GameEngine.TARGET_PENALTY;

    private static final class User {
        final String token;
        String name;
        String roomCode;
        int seat = -1;

        User(String token, String name) {
            this.token = token;
            this.name = name;
        }
    }

    private static final class Seat {
        String token; // null у бота
        String name;
        boolean bot;

        Seat(String token, String name, boolean bot) {
            this.token = token;
            this.name = name;
            this.bot = bot;
        }
    }

    private static final class Room {
        String code;
        String hostToken;
        final Seat[] seats = new Seat[4];
        int mode = GameEngine.MODE_TEAM;
        int aiLevel = 1;
        String phase = "lobby";
        GameEngine.Round round;
        int[] penalties = new int[]{0, 0, 0, 0};
        int roundNumber = 0;
        int dealerSeat = 0;
        GameEngine.RoundResult roundResult;
        int gameWinnerTeam = -1;
        int version = 0;
        long updatedAt = System.currentTimeMillis();
        long nextRoundAt = 0;
        ScheduledFuture<?> aiFuture;
        ScheduledFuture<?> nextFuture;
        int aiSeq = 0;
        int nextSeq = 0;
    }

    private final Map<String, User> users = new HashMap<>();
    private final Map<String, Room> rooms = new HashMap<>();
    private final Random rng = new Random();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);

    // ------------------------------------------------------------------ HTTP API

    public synchronized JSONObject handle(String method, String path, String query, String body) {
        try {
            JSONObject request = (body == null || body.trim().isEmpty())
                ? new JSONObject() : new JSONObject(body);
            switch (path) {
                case "/api/auth":
                    return auth(request);
                case "/api/create":
                    return createRoom(request);
                case "/api/join":
                    return joinRoom(request);
                case "/api/leave":
                    return leave(request);
                case "/api/set_mode":
                    return setMode(request);
                case "/api/set_ai_level":
                    return setAiLevel(request);
                case "/api/start":
                    return start(request);
                case "/api/action":
                    return action(request);
                case "/api/next_round":
                    return nextRound(request);
                case "/api/new_game":
                    return newGame(request);
                case "/api/state": {
                    String token = request.optString("token", "");
                    if (token.isEmpty()) token = queryParam(query, "token");
                    return state(token);
                }
                default:
                    return error("Неизвестный метод");
            }
        } catch (Exception e) {
            e.printStackTrace();
            return error("Ошибка сервера");
        }
    }

    public synchronized JSONObject health() {
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("service", "kozel-online");
        out.put("status", "online");
        out.put("rooms", rooms.size());
        return out;
    }

    // ------------------------------------------------------------------ пользователи

    private JSONObject auth(JSONObject request) {
        String token = request.optString("token", "");
        String rawName = request.optString("name", "");
        User user = token.isEmpty() ? null : users.get(token);
        if (user == null) {
            String newToken = UUID.randomUUID().toString().replace("-", "");
            user = new User(newToken, cleanName(rawName, "Игрок"));
            users.put(newToken, user);
        } else if (!rawName.isEmpty()) {
            user.name = cleanName(rawName, user.name);
        }

        Room room = roomOf(user);
        if (room == null) {
            user.roomCode = null;
            user.seat = -1;
        } else {
            Seat seat = room.seats[user.seat];
            if (seat == null || seat.bot || seat.token == null || !seat.token.equals(user.token)) {
                room = null;
                user.roomCode = null;
                user.seat = -1;
            } else {
                seat.name = user.name;
                touch(room);
            }
        }

        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("token", user.token);
        out.put("name", user.name);
        out.put("room", room == null ? JSONObject.NULL : roomJson(room, user));
        return out;
    }

    private String requireToken(JSONObject request) {
        return request.optString("token", "");
    }

    private User userOrNull(JSONObject request) {
        String token = requireToken(request);
        if (token.isEmpty()) return null;
        return users.get(token);
    }

    private User userOrError(JSONObject request, JSONObject[] errorOut) {
        User user = userOrNull(request);
        if (user == null) {
            errorOut[0] = error("Сессия не найдена — войдите заново");
        }
        return user;
    }

    private Room roomOf(User user) {
        if (user == null || user.roomCode == null) return null;
        Room room = rooms.get(user.roomCode);
        if (room == null) {
            user.roomCode = null;
            user.seat = -1;
        }
        return room;
    }

    // ------------------------------------------------------------------ комнаты

    private JSONObject createRoom(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        if (user.roomCode != null) leaveRoom(user);
        String code = newRoomCode();
        Room room = new Room();
        room.code = code;
        room.hostToken = user.token;
        room.seats[0] = new Seat(user.token, user.name, false);
        rooms.put(code, room);
        user.roomCode = code;
        user.seat = 0;
        touch(room);
        return okRoom(user, room);
    }

    private JSONObject joinRoom(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        String code = request.optString("code", "").trim().toUpperCase();
        Room target = rooms.get(code);
        if (code.isEmpty() || target == null) return error("Стол не найден");
        if (user.roomCode != null && user.roomCode.equals(code)) {
            Room room = roomOf(user);
            return room == null ? error("Стол не найден") : okRoom(user, room);
        }
        if (!"lobby".equals(target.phase)) return error("Игра уже идёт");
        int freeSeat = freeSeat(target);
        if (freeSeat == -1) return error("За столом уже четыре игрока");
        if (user.roomCode != null) leaveRoom(user);
        target = rooms.get(code);
        if (target == null) return error("Стол не найден");
        if (!"lobby".equals(target.phase)) return error("Игра уже идёт");
        freeSeat = freeSeat(target);
        if (freeSeat == -1) return error("За столом уже четыре игрока");
        target.seats[freeSeat] = new Seat(user.token, user.name, false);
        user.roomCode = code;
        user.seat = freeSeat;
        touch(target);
        return okRoom(user, target);
    }

    private JSONObject leave(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        leaveRoom(user);
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("room", JSONObject.NULL);
        return out;
    }

    private JSONObject setMode(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        Room room = roomOf(user);
        if (room == null) return error("Вы не за столом");
        if (!"lobby".equals(room.phase)) return error("Режим можно менять только в лобби");
        if (!user.token.equals(room.hostToken)) return error("Это может сделать только хозяин стола");
        int mode = request.optInt("mode", room.mode);
        if (mode != GameEngine.MODE_TEAM && mode != GameEngine.MODE_FFA) {
            return error("Неизвестный режим");
        }
        room.mode = mode;
        touch(room);
        return okRoom(user, room);
    }

    private JSONObject setAiLevel(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        Room room = roomOf(user);
        if (room == null) return error("Вы не за столом");
        if (!"lobby".equals(room.phase)) return error("Силу ИИ можно менять только в лобби");
        if (!user.token.equals(room.hostToken)) return error("Это может сделать только хозяин стола");
        int level = request.optInt("level", room.aiLevel);
        if (level < 0 || level >= AI.LEVELS.length) return error("Неизвестный уровень ИИ");
        room.aiLevel = level;
        touch(room);
        return okRoom(user, room);
    }

    private JSONObject start(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        Room room = roomOf(user);
        if (room == null) return error("Вы не за столом");
        if (!"lobby".equals(room.phase)) return error("Игра уже началась");
        if (!user.token.equals(room.hostToken)) return error("Начать игру может только хозяин стола");
        fillEmptySeatsWithBots(room);
        startNextRound(room, true);
        return okRoom(user, room);
    }

    private JSONObject action(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        Room room = roomOf(user);
        if (room == null) return error("Вы не за столом");
        if (!"playing".equals(room.phase) || room.round == null) return error("Сейчас нет розыгрыша");

        JSONObject actionJson = request.optJSONObject("action");
        if (actionJson == null) return error("Нет действия");
        int type = actionJson.optInt("type", -1);
        List<String> cards = new ArrayList<>();
        JSONArray cardsJson = actionJson.optJSONArray("cards");
        if (cardsJson != null) {
            for (int i = 0; i < cardsJson.length(); i++) cards.add(cardsJson.optString(i, ""));
        }
        GameEngine.Action action;
        try {
            action = new GameEngine.Action(type, cards);
        } catch (RuntimeException e) {
            return error("Некорректное действие");
        }

        cancelAi(room);
        GameEngine.ActionResult result;
        try {
            result = GameEngine.applyAction(room.round, user.seat, action);
        } catch (RuntimeException e) {
            scheduleTurn(room);
            return error(e.getMessage() == null ? "Так ходить нельзя" : e.getMessage());
        }
        afterAction(room, result);
        return okRoom(user, room);
    }

    private JSONObject nextRound(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        Room room = roomOf(user);
        if (room == null) return error("Вы не за столом");
        if (!"roundEnd".equals(room.phase)) return error("Сейчас не время начинать следующий кон");
        if (!user.token.equals(room.hostToken)) return error("Это может сделать только хозяин стола");
        cancelNext(room);
        startNextRound(room, false);
        return okRoom(user, room);
    }

    private JSONObject newGame(JSONObject request) {
        User user = userOrNull(request);
        if (user == null) return error("Сессия не найдена");
        Room room = roomOf(user);
        if (room == null) return error("Вы не за столом");
        if (!"gameOver".equals(room.phase)) return error("Матч ещё не завершён");
        if (!user.token.equals(room.hostToken)) return error("Это может сделать только хозяин стола");
        startNextRound(room, true);
        return okRoom(user, room);
    }

    private JSONObject state(String token) {
        if (token == null || token.isEmpty()) return error("Нужен токен");
        User user = users.get(token);
        if (user == null) return error("Сессия не найдена");
        Room room = roomOf(user);
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("room", room == null ? JSONObject.NULL : roomJson(room, user));
        return out;
    }

    private JSONObject okRoom(User user, Room room) {
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("room", roomJson(room, user));
        return out;
    }

    private JSONObject error(String message) {
        JSONObject out = new JSONObject();
        out.put("ok", false);
        out.put("error", message == null ? "Ошибка" : message);
        return out;
    }

    // ------------------------------------------------------------------ игровой процесс

    private void startNextRound(Room room, boolean newGame) {
        cancelAi(room);
        cancelNext(room);
        if (newGame) {
            room.penalties = new int[]{0, 0, 0, 0};
            room.roundNumber = 0;
            room.gameWinnerTeam = -1;
            room.roundResult = null;
        }
        fillEmptySeatsWithBots(room);
        if (room.roundNumber == 0) room.dealerSeat = rng.nextInt(4);
        else room.dealerSeat = (room.dealerSeat + 1) % 4;
        room.roundNumber++;
        room.round = GameEngine.createRound(room.dealerSeat, room.mode, rng);
        room.phase = "playing";
        room.roundResult = null;
        room.gameWinnerTeam = -1;
        room.nextRoundAt = 0;
        touch(room);
        scheduleTurn(room);
    }

    private void afterAction(Room room, GameEngine.ActionResult result) {
        if (result != null && result.roundOver) {
            cancelAi(room);
            GameEngine.RoundResult rr =
                GameEngine.roundResult(room.round, room.penalties, TARGET);
            room.penalties = rr.penalties;
            room.roundResult = rr;
            room.gameWinnerTeam = rr.gameWinnerTeam;
            if (rr.gameOver) {
                room.phase = "gameOver";
                cancelNext(room);
            } else {
                room.phase = "roundEnd";
                scheduleNext(room);
            }
        } else {
            scheduleTurn(room);
        }
        touch(room);
    }

    private void cancelAi(Room room) {
        room.aiSeq++;
        if (room.aiFuture != null) {
            room.aiFuture.cancel(false);
            room.aiFuture = null;
        }
    }

    private void cancelNext(Room room) {
        room.nextSeq++;
        if (room.nextFuture != null) {
            room.nextFuture.cancel(false);
            room.nextFuture = null;
        }
        room.nextRoundAt = 0;
    }

    private void scheduleTurn(Room room) {
        cancelAi(room);
        if (!"playing".equals(room.phase) || room.round == null) return;
        int seat = room.round.turnSeat;
        if (seat < 0 || seat > 3) return;
        Seat s = room.seats[seat];
        if (s == null || !s.bot) return;
        final String code = room.code;
        final int expectedSeat = seat;
        final int seq = room.aiSeq;
        room.aiFuture = scheduler.schedule(
            () -> aiTurn(code, expectedSeat, seq),
            AI_DELAY_MS,
            TimeUnit.MILLISECONDS
        );
    }

    private synchronized void aiTurn(String code, int seat, int seq) {
        Room room = rooms.get(code);
        if (room == null) return;
        if (seq != room.aiSeq) return;
        if (!"playing".equals(room.phase) || room.round == null) return;
        if (room.round.turnSeat != seat) return;
        Seat s = room.seats[seat];
        if (s == null || !s.bot) return;
        room.aiFuture = null;

        GameEngine.Action action = null;
        try {
            GameEngine.Action special = GameEngine.specialAction(room.round, seat);
            if (special != null && AI.wantsSpecial(room.round, seat,
                AI.LEVELS[room.aiLevel], rng)) {
                action = special;
            } else {
                action = AI.chooseAction(room.round, seat, AI.LEVELS[room.aiLevel], rng);
            }
        } catch (RuntimeException e) {
            try {
                action = AI.randomAction(room.round, seat, rng);
            } catch (RuntimeException ignored) {
                return;
            }
        }

        GameEngine.ActionResult result;
        try {
            result = GameEngine.applyAction(room.round, seat, action);
        } catch (RuntimeException e) {
            try {
                GameEngine.Action fallback = AI.randomAction(room.round, seat, rng);
                result = GameEngine.applyAction(room.round, seat, fallback);
            } catch (RuntimeException ignored) {
                return;
            }
        }
        afterAction(room, result);
    }

    private void scheduleNext(Room room) {
        cancelNext(room);
        if (!"roundEnd".equals(room.phase)) return;
        room.nextRoundAt = System.currentTimeMillis() + NEXT_ROUND_DELAY_MS;
        final String code = room.code;
        final int seq = room.nextSeq;
        room.nextFuture = scheduler.schedule(
            () -> autoNext(code, seq),
            NEXT_ROUND_DELAY_MS,
            TimeUnit.MILLISECONDS
        );
    }

    private synchronized void autoNext(String code, int seq) {
        Room room = rooms.get(code);
        if (room == null) return;
        if (seq != room.nextSeq) return;
        if (!"roundEnd".equals(room.phase)) return;
        room.nextFuture = null;
        startNextRound(room, false);
    }

    private void fillEmptySeatsWithBots(Room room) {
        for (int i = 0; i < 4; i++) {
            if (room.seats[i] == null || room.seats[i].bot) {
                if (room.seats[i] == null) {
                    room.seats[i] = new Seat(null, botName(room), true);
                }
            }
        }
    }

    private String botName(Room room) {
        Set<String> used = new HashSet<>();
        for (Seat s : room.seats) if (s != null) used.add(s.name);
        for (String name : BOT_NAMES) if (!used.contains(name)) return name;
        int n = 2;
        while (used.contains("ИИ-" + n)) n++;
        return "ИИ-" + n;
    }

    private int freeSeat(Room room) {
        for (int i = 0; i < 4; i++) if (room.seats[i] == null) return i;
        return -1;
    }

    private void leaveRoom(User user) {
        Room room = roomOf(user);
        if (room == null) {
            user.roomCode = null;
            user.seat = -1;
            return;
        }
        int seatIndex = user.seat;
        Seat seat = (seatIndex >= 0 && seatIndex < 4) ? room.seats[seatIndex] : null;
        if (seat == null || seat.bot || seat.token == null || !seat.token.equals(user.token)) {
            user.roomCode = null;
            user.seat = -1;
            return;
        }
        user.roomCode = null;
        user.seat = -1;

        if ("lobby".equals(room.phase)) {
            room.seats[seatIndex] = null;
        } else {
            room.seats[seatIndex] = new Seat(null, seat.name + " (бот)", true);
            cancelAi(room);
            if ("playing".equals(room.phase)) scheduleTurn(room);
        }

        if (!reassignHost(room)) {
            destroyRoom(room);
            return;
        }
        touch(room);
    }

    private boolean reassignHost(Room room) {
        boolean hostActive = false;
        for (Seat s : room.seats) {
            if (s != null && !s.bot && s.token != null && s.token.equals(room.hostToken)) {
                hostActive = true;
                break;
            }
        }
        if (hostActive) return true;
        String next = null;
        for (Seat s : room.seats) {
            if (s != null && !s.bot && s.token != null) {
                next = s.token;
                break;
            }
        }
        room.hostToken = next;
        return next != null;
    }

    private void destroyRoom(Room room) {
        cancelAi(room);
        cancelNext(room);
        rooms.remove(room.code);
        for (Seat s : room.seats) {
            if (s == null || s.bot || s.token == null) continue;
            User u = users.get(s.token);
            if (u != null && room.code.equals(u.roomCode)) {
                u.roomCode = null;
                u.seat = -1;
            }
        }
    }

    private void touch(Room room) {
        room.version++;
        room.updatedAt = System.currentTimeMillis();
    }

    private String newRoomCode() {
        for (int attempt = 0; attempt < 100; attempt++) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                b.append(CODE_ALPHABET.charAt(rng.nextInt(CODE_ALPHABET.length())));
            }
            String code = b.toString();
            if (!rooms.containsKey(code)) return code;
        }
        return UUID.randomUUID().toString().substring(0, 4).toUpperCase();
    }

    // ------------------------------------------------------------------ JSON состояния

    private JSONObject roomJson(Room room, User viewer) {
        int offset = viewer.seat;
        JSONObject out = new JSONObject();
        out.put("code", room.code);
        out.put("phase", room.phase);
        out.put("mode", room.mode);
        out.put("aiLevel", room.aiLevel);
        out.put("youSeat", 0);
        out.put("hostSeat", relSeat(hostSeat(room), offset));
        out.put("penalties", rotateInts(room.penalties, offset));
        out.put("roundNumber", room.roundNumber);
        out.put("version", room.version);
        out.put("serverTime", System.currentTimeMillis());
        out.put("nextRoundAt", room.nextRoundAt);
        out.put("gameWinnerTeam", relTeam(room.gameWinnerTeam, viewer.seat));
        out.put("round", room.round == null ? JSONObject.NULL : roundJson(room.round, viewer.seat));
        out.put("roundResult", room.roundResult == null
            ? JSONObject.NULL : roundResultJson(room.roundResult, viewer.seat));

        JSONArray seats = new JSONArray();
        for (int i = 0; i < 4; i++) {
            Seat s = room.seats[(i + offset) % 4];
            if (s == null) {
                seats.put(JSONObject.NULL);
            } else {
                JSONObject so = new JSONObject();
                so.put("name", s.name);
                so.put("bot", s.bot);
                seats.put(so);
            }
        }
        out.put("seats", seats);
        return out;
    }

    private JSONObject roundJson(GameEngine.Round round, int offset) {
        JSONObject o = new JSONObject();
        o.put("trumpSuit", round.trumpSuit);
        o.put("turnSeat", relSeat(round.turnSeat, offset));
        o.put("dealerSeat", relSeat(round.dealerSeat, offset));
        o.put("playerPoints", rotateInts(round.playerPoints, offset));
        JSONArray plays = new JSONArray();
        for (GameEngine.TrickPlay play : round.trickPlays) {
            JSONObject po = new JSONObject();
            po.put("seat", relSeat(play.seat, offset));
            po.put("cards", new JSONArray(play.cards));
            po.put("beat", play.beat);
            po.put("special", play.special);
            plays.put(po);
        }
        o.put("trickPlays", plays);
        o.put("trickSize", round.trickSize);
        o.put("trickLeader", relSeat(round.trickLeader, offset));
        o.put("currentBestSeat", relSeat(round.currentBestSeat, offset));
        o.put("currentBestCards", new JSONArray(round.currentBestCards));
        o.put("currentBestSuit", round.currentBestSuit == null ? JSONObject.NULL : round.currentBestSuit);
        o.put("specialUsedThisTrick", round.specialUsedThisTrick);
        o.put("trickActive", round.trickActive);
        o.put("trickNumber", round.trickNumber);
        o.put("hand", new JSONArray(round.hands.get(offset)));
        JSONArray counts = new JSONArray();
        for (int i = 0; i < 4; i++) counts.put(round.hands.get((i + offset) % 4).size());
        o.put("handCounts", counts);
        o.put("deckCount", round.deck.size());
        return o;
    }

    private JSONObject roundResultJson(GameEngine.RoundResult rr, int offset) {
        int parity = offset % 2;
        JSONObject o = new JSONObject();
        o.put("mode", rr.mode);
        int[] sp = rotateIntArray(rr.seatPoints, offset);
        o.put("seatPoints", new JSONArray(sp));
        o.put("teamPoints", new JSONArray(new int[]{sp[0] + sp[2], sp[1] + sp[3]}));
        o.put("winnerTeam", relTeam(rr.winnerTeam, parity));
        o.put("roundWinners", rotateSeats(rr.roundWinners, offset));
        o.put("tie", rr.tie);
        o.put("penaltyAdded", new JSONArray(rotateInts(rr.penaltyAdded, offset)));
        o.put("penalties", new JSONArray(rotateInts(rr.penalties, offset)));
        o.put("gameOver", rr.gameOver);
        o.put("gameWinnerTeam", relTeam(rr.gameWinnerTeam, parity));
        o.put("gameWinnerSeats", rotateSeats(rr.gameWinnerSeats, offset));
        o.put("gameLoserSeats", rotateSeats(rr.gameLoserSeats, offset));
        return o;
    }

    private JSONArray rotateSeats(int[] seats, int offset) {
        JSONArray arr = new JSONArray();
        for (int seat : seats) arr.put(relSeat(seat, offset));
        return arr;
    }

    private JSONArray rotateInts(int[] values, int offset) {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < 4; i++) arr.put(values[(i + offset) % 4]);
        return arr;
    }

    private int[] rotateIntArray(int[] values, int offset) {
        int[] result = new int[4];
        for (int i = 0; i < 4; i++) result[i] = values[(i + offset) % 4];
        return result;
    }

    private int relSeat(int actualSeat, int offset) {
        if (actualSeat < 0) return -1;
        return (actualSeat - offset + 4) % 4;
    }

    private int relTeam(int actualTeam, int viewerSeat) {
        if (actualTeam < 0) return -1;
        return (actualTeam - (viewerSeat % 2) + 2) % 2;
    }

    private int hostSeat(Room room) {
        for (int i = 0; i < 4; i++) {
            Seat s = room.seats[i];
            if (s != null && !s.bot && s.token != null && s.token.equals(room.hostToken)) return i;
        }
        return -1;
    }

    private String cleanName(String raw, String fallback) {
        if (raw == null) return fallback;
        String s = raw.replaceAll("[\\u0000-\\u001f\\u007f]", "")
            .replaceAll("\\s+", " ")
            .trim();
        if (s.length() > 16) s = s.substring(0, 16);
        return s.isEmpty() ? fallback : s;
    }

    private String queryParam(String query, String name) {
        if (query == null) return "";
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq >= 0 ? pair.substring(0, eq) : pair;
            String value = eq >= 0 ? pair.substring(eq + 1) : "";
            try {
                key = URLDecoder.decode(key, "UTF-8");
                value = URLDecoder.decode(value, "UTF-8");
            } catch (Exception ignored) {
                // оставляем как есть
            }
            if (key.equals(name)) return value;
        }
        return "";
    }
}
