package com.github.codeboy.api;

import com.github.codeboy.OpenMensa;
import com.github.codeboy.Util;
import com.github.codeboy.cache.MensaCacheManager;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.IOException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.Calendar.*;

/**
 * RWTH Aachen canteens, scraped from the Studierendenwerk website.
 *
 * Since the 2026 site rewrite the menu is rendered one day per request:
 * {@code /essen/?msp_mensa=<id>&msp_day=yyyy-MM-dd}.
 */
public class RWTHMensa implements Mensa {

    // Mapping of allergen codes to their full descriptions
    private static final Map<String, String> ALLERGEN_MAP = new HashMap<>();

    static {
        // Additives (numbered)
        ALLERGEN_MAP.put("1", "Farbstoff");
        ALLERGEN_MAP.put("2", "Konservierungsstoff");
        ALLERGEN_MAP.put("3", "Antioxidationsmittel");
        ALLERGEN_MAP.put("4", "Geschmacksverstärker");
        ALLERGEN_MAP.put("5", "geschwefelt");
        ALLERGEN_MAP.put("6", "geschwärzt");
        ALLERGEN_MAP.put("7", "gewachst");
        ALLERGEN_MAP.put("8", "Phosphat");
        ALLERGEN_MAP.put("9", "Süßungsmittel");
        ALLERGEN_MAP.put("10", "enthält eine Phenylalaninquelle");

        // Main allergen categories (letters)
        ALLERGEN_MAP.put("A", "Gluten");
        ALLERGEN_MAP.put("A1", "Weizen");
        ALLERGEN_MAP.put("A2", "Roggen");
        ALLERGEN_MAP.put("A3", "Gerste");
        ALLERGEN_MAP.put("A4", "Hafer");
        ALLERGEN_MAP.put("A5", "Dinkel");
        ALLERGEN_MAP.put("B", "Sellerie");
        ALLERGEN_MAP.put("C", "Krebstiere");
        ALLERGEN_MAP.put("D", "Eier");
        ALLERGEN_MAP.put("E", "Fische");
        ALLERGEN_MAP.put("F", "Erdnüsse");
        ALLERGEN_MAP.put("G", "Sojabohnen");
        ALLERGEN_MAP.put("H", "Milch");
        ALLERGEN_MAP.put("I", "Schalenfrüchte");
        ALLERGEN_MAP.put("I1", "Mandeln");
        ALLERGEN_MAP.put("I2", "Haselnüsse");
        ALLERGEN_MAP.put("I3", "Walnüsse");
        ALLERGEN_MAP.put("I4", "Kaschunüsse");
        ALLERGEN_MAP.put("I5", "Pecannüsse");
        ALLERGEN_MAP.put("I6", "Paranüsse");
        ALLERGEN_MAP.put("I7", "Pistazien");
        ALLERGEN_MAP.put("I8", "Macadamianüsse");
        ALLERGEN_MAP.put("J", "Senf");
        ALLERGEN_MAP.put("K", "Sesamsamen");
        ALLERGEN_MAP.put("L", "Schwefeldioxid oder Sulfite");
        ALLERGEN_MAP.put("M", "Lupinen");
        ALLERGEN_MAP.put("N", "Weichtiere");
    }

    private static final String BASE_URL = "https://www.studierendenwerk-aachen.de/essen/";

    /**
     * Maps OpenMensa canteen ids to the Studierendenwerk's internal ids.
     */
    public static void injectRWTHCanteens(HashMap<Integer, Mensa> canteens) {
        injectCanteen(canteens, 187, 3366, "Aachen, Mensa Academica");
        injectCanteen(canteens, 96, 3361);
        injectCanteen(canteens, 97, 3365);
        injectCanteen(canteens, 95, 3363);
        injectCanteen(canteens, 94, 6138);
        injectCanteen(canteens, 98, 3362);
        injectCanteen(canteens, 99, 3359, "Aachen, KMAC");
        injectCanteen(canteens, 100, 3364);
        // Mensa Südpark (OpenMensa 93) was intentionally skipped before; the new
        // site has a stable id but the OpenMensa canteen is not canteen-mapped.
    }

    public static void main(String[] args) {
        OpenMensa.getInstance().reloadCanteens();
        String date = args.length > 0 ? args[0] : Util.dateToString(new Date());
        List<Meal> meals = OpenMensa.getInstance().getMensa(187).getMeals(date, true);
        for (Meal meal : meals) {
            System.out.println("\n" + meal.getName() + "\n");
            for (String s : meal.getNotes()) {
                System.out.println("\"" + s + "\"");
            }
        }
    }

    private static void injectCanteen(HashMap<Integer, Mensa> canteens, int id, int mspMensaId) {
        injectCanteen(canteens, id, mspMensaId, null);
    }

    private static void injectCanteen(HashMap<Integer, Mensa> canteens, int id, int mspMensaId, String overwriteName) {
        Mensa original = canteens.get(id);
        RWTHMensa rwthMensa = new RWTHMensa(original, mspMensaId, overwriteName, id);
        canteens.put(id, rwthMensa);// override the original mensa
    }

    private final Mensa original;
    private final int mspMensaId;
    private final String overwriteName;
    private final int id;
    private final Map<String, OpeningTimes> openingTimesMap = new HashMap<>();

    public RWTHMensa(Mensa original, int mspMensaId, String overwriteName, int id) {
        this.original = original;
        this.mspMensaId = mspMensaId;
        this.overwriteName = overwriteName;
        this.id = id;
    }

    private MensaCacheManager getCacheManager() {
        return OpenMensa.getInstance().getCacheManager();
    }

    private void loadOpeningHours(Document doc) {
        Element value = doc.selectFirst("div.msp-oeffnungszeiten span.msp-value");
        if (value == null)
            return;

        String[] lines = value.html().split("(?i)<br\\s*/?>");
        Pattern pattern = Pattern.compile(
                "(Mo|Di|Mi|Do|Fr|Sa|So)\\.?(?:\\s*[–-]\\s*(Mo|Di|Mi|Do|Fr|Sa|So)\\.?)?\\s*:\\s*(\\d{1,2}):(\\d{2})\\s*[–-]\\s*(\\d{1,2}):(\\d{2})");

        openingTimesMap.clear();
        boolean matched = false;
        for (String raw : lines) {
            String line = Jsoup.parse(raw).text().trim();
            if (line.isEmpty())
                continue;
            Matcher matcher = pattern.matcher(line);
            if (!matcher.find()) {
                if (matched)
                    break; // first block is the canteen, later ones are cafés
                continue;
            }
            matched = true;
            String startDay = matcher.group(1);
            String endDay = matcher.group(2) == null ? startDay : matcher.group(2);
            float startTime = Integer.parseInt(matcher.group(3)) + Integer.parseInt(matcher.group(4)) / 60f;
            float endTime = Integer.parseInt(matcher.group(5)) + Integer.parseInt(matcher.group(6)) / 60f;
            String day = startDay;
            while (true) {
                openingTimesMap.put(day, new OpeningTimes(startTime, endTime));
                if (day.equals(endDay))
                    break;
                day = getNextDay(day);
            }
        }
    }

    // Helper function to get the next day in the week (e.g., "Mo" -> "Di")
    private static String getNextDay(String day) {
        switch (day) {
            case "Mo":
                return "Di";
            case "Di":
                return "Mi";
            case "Mi":
                return "Do";
            case "Do":
                return "Fr";
            case "Fr":
                return "Sa";
            case "Sa":
                return "So";
            case "So":
                return "Mo";
            default:
                throw new IllegalArgumentException(day);
        }
    }

    public void loadNewMeals() {
        try {
            loadMeals(Util.dateToString(new Date()));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private void loadMeals(String date) throws IOException {
        String url = BASE_URL + "?msp_mensa=" + mspMensaId + "&msp_day=" + date;
        Document doc = Jsoup.connect(url).get();
        loadOpeningHours(doc);

        List<Meal> mealsForDay = new ArrayList<>();
        for (Element entry : doc.select("li.msp-gericht")) {
            Element nameElement = entry.selectFirst("span.msp-gericht-name");
            if (nameElement == null)
                continue;
            String name = nameElement.ownText().replaceAll("\\s+", " ").trim();
            if (name.isEmpty())
                continue;

            Element categoryElement = entry.selectFirst(".msp-gericht-kategorie");
            String category = categoryElement == null ? ""
                    : categoryElement.text().replaceAll(":\\s*$", "").trim();

            Set<String> notes = new LinkedHashSet<>();
            for (Element icon : entry.select("span.msp-diet-icon")) {
                String label = icon.attr("aria-label").trim();
                if (!label.isEmpty())
                    notes.add(normalizeDietLabel(label));
            }
            for (Element sup : entry.select("sup.msp-code")) {
                for (String code : sup.text().split(",")) {
                    code = code.trim();
                    if (!code.isEmpty())
                        notes.add(ALLERGEN_MAP.getOrDefault(code, code));
                }
            }

            String students = extractPrice(entry, "msp-preis-student");
            String employees = extractPrice(entry, "msp-preis-mitarbeiter");
            String others = extractPrice(entry, "msp-preis-gast");

            mealsForDay.add(new Meal(name, category, new ArrayList<>(notes),
                    new Prices(students, employees, null, others)));
        }

        getCacheManager().cacheMeals(id, date, mealsForDay);
    }

    private static String normalizeDietLabel(String label) {
        switch (label) {
            case "Vegan":
                return "vegan";
            case "Vegetarisch":
                return "vegetarisch";
            default:
                return label;
        }
    }

    private static String extractPrice(Element entry, String cssClass) {
        Element element = entry.selectFirst("span." + cssClass);
        if (element == null)
            return null;
        String text = element.text()
                .replace("€", "")
                .replace("\u00a0", " ")
                .replace(",", ".")
                .trim();
        return text.isEmpty() ? null : text;
    }

    public void reloadMeals() throws IOException {
        loadMeals(Util.dateToString(new Date()));
    }

    private OpeningTimes getOpeningTimes(Date date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        int dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK);

        String day = getDayName(dayOfWeek);
        OpeningTimes openingTimes = openingTimesMap.get(day);
        if (openingTimes == null)
            return OpeningTimes.closed;
        return openingTimes;
    }

    String getDayName(int dayOfWeek) {
        switch (dayOfWeek) {
            case SUNDAY:
                return "So";
            case MONDAY:
                return "Mo";
            case TUESDAY:
                return "Di";
            case WEDNESDAY:
                return "Mi";
            case THURSDAY:
                return "Do";
            case FRIDAY:
                return "Fr";
            case SATURDAY:
                return "Sa";
            default:
                throw new IllegalStateException("Unexpected value: " + dayOfWeek);
        }
    }

    @Override
    public List<Meal> getMeals(Date date) {
        return getMeals(Util.dateToString(date));
    }

    @Override
    public List<Meal> getMeals(Date date, boolean bypassCache) {
        return getMeals(Util.dateToString(date), bypassCache);
    }

    @Override
    public List<Meal> getMeals(String date) {
        return getMeals(date, false);
    }

    @Override
    public List<Meal> getMeals(String date, boolean bypassCache) {
        if (!bypassCache) {
            List<Meal> cachedMeals = getCacheManager().getCachedMeals(id, date);
            if (cachedMeals != null) {
                return cachedMeals;
            }
        }

        try {
            loadMeals(date);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        List<Meal> freshMeals = getCacheManager().getCachedMeals(id, date);
        return freshMeals != null ? freshMeals : Collections.emptyList();
    }

    @Override
    public boolean isOpen() {
        return isOpen(new Date());
    }

    @Override
    public boolean isOpen(Date date) {
        return isOpen(Util.dateToString(date));
    }

    @Override
    public boolean isOpen(String date) {
        return !getMeals(date).isEmpty();
    }

    @Override
    public int getId() {
        return id;
    }

    @Override
    public String getName() {
        if (overwriteName != null) {
            return overwriteName;
        } else if (original == null) {
            return "Mensa " + mspMensaId;
        }
        return original.getName();
    }

    @Override
    public String getCity() {
        if (original == null) {
            return "Aachen";
        }
        return original.getCity();
    }

    @Override
    public String getAddress() {
        if (original == null) {
            return "unknown";
        }
        return original.getAddress();
    }

    @Override
    public List<Double> getCoordinates() {
        if (original == null) {
            Double[] d = {0.0, 0.0};
            return Arrays.asList(d);
        }
        return original.getCoordinates();
    }

    @Override
    public boolean hasOpeningHours() {
        return true;
    }

    @Override
    public float getOpeningTime(Date date) {
        return getOpeningTimes(date).startTime;
    }

    @Override
    public float getClosingTime(Date date) {
        return getOpeningTimes(date).endTime;
    }
}
