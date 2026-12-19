package com.intermanage.backend.common.component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kroki makra Mercalys: linia {@code #STEP|nazwa} przed każdą pozycją (plik, kod, karta), {@code #ENDSTEPS} po
 * ostatniej. Odtwarzacz (AutoJob od 0.89) przy błędzie zaczyna opis od {@code #DONE|n} (ile kroków skończyło się przed
 * błędem) i nazywa krok, na którym stanął; starszy pomija te linie jak komentarz. Wznowienie to to samo makro: początek
 * (otwarcie Mercalys i ekranu), kroki od pierwszego nieskończonego i koniec. Krok musi więc działać sam po początku
 * makra, a jego etykiety (LABEL) nie mogą wychodzić poza niego.
 */
public final class MacroSteps {

    public static final String END = "#ENDSTEPS";
    private static final String STEP = "#STEP|";
    private static final Pattern DONE = Pattern.compile("(?m)^#DONE\\|(\\d{1,6})[ \\t]*(?:\\r?\\n|$)");

    private MacroSteps() {
    }

    /** Linia kroku; nazwa w jednej linii, bez {@code |} na początku pola. */
    public static String step(String name) {
        return STEP + (name == null ? "" : name.replaceAll("[\\r\\n]+", " ").strip());
    }

    public static int count(String macro) {
        return names(macro).size();
    }

    public static List<String> names(String macro) {
        List<String> names = new ArrayList<>();
        for (String line : lines(macro)) {
            if (line.strip().startsWith(STEP)) {
                names.add(line.strip().substring(STEP.length()).strip());
            }
        }
        return names;
    }

    /** Nazwy pierwszych {@code done} kroków, czyli skończonych przed błędem ({@code null} = nie wiadomo). */
    public static List<String> finished(String macro, Integer done) {
        List<String> names = names(macro);
        return done == null ? List.of() : names.subList(0, Math.clamp(done, 0, names.size()));
    }

    /** Opis wyniku bez linii {@code #DONE} i liczba skończonych kroków z niej ({@code null}, gdy jej nie było). */
    public record Result(String message, Integer done) {
    }

    public static Result result(String message) {
        if (message == null) {
            return new Result(null, null);
        }
        Matcher matcher = DONE.matcher(message);
        if (!matcher.find()) {
            return new Result(message, null);
        }
        String rest = (message.substring(0, matcher.start()) + message.substring(matcher.end())).strip();
        return new Result(rest.isEmpty() ? null : rest, Integer.parseInt(matcher.group(1)));
    }

    /** Makro bez pierwszych {@code done} kroków: początek, reszta kroków i koniec. */
    public static String remaining(String macro, int done) {
        return remaining(macro, done, UnaryOperator.identity());
    }

    /**
     * Jak {@link #remaining(String, int)}, a początek makra zamienia {@code head}: gdy początek coś zakłada (np.
     * operację promocji, którą wcześniejsze kroki już wypełniły), wznowienie ma go tylko otworzyć.
     */
    public static String remaining(String macro, int done, UnaryOperator<List<String>> head) {
        List<String> start = new ArrayList<>();
        List<List<String>> steps = new ArrayList<>();
        List<String> tail = new ArrayList<>();
        boolean ended = false;
        for (String line : lines(macro)) {
            String text = line.strip();
            if (ended) {
                tail.add(line);
            } else if (text.equals(END)) {
                ended = true;
                tail.add(line);
            } else if (text.startsWith(STEP)) {
                steps.add(new ArrayList<>(List.of(line)));
            } else if (steps.isEmpty()) {
                start.add(line);
            } else {
                steps.getLast().add(line);
            }
        }
        if (done < 0 || done >= steps.size()) {
            throw new IllegalArgumentException("Makro ma " + steps.size() + " kroków, skończonych: " + done);
        }
        List<String> out = new ArrayList<>(done == 0 ? start : head.apply(List.copyOf(start)));
        steps.subList(done, steps.size()).forEach(out::addAll);
        out.addAll(tail);
        return String.join("\r\n", out) + "\r\n";
    }

    private static List<String> lines(String macro) {
        if (macro == null || macro.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>(List.of(macro.split("\\r?\\n", -1)));
        if (!lines.isEmpty() && lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        return lines;
    }
}
