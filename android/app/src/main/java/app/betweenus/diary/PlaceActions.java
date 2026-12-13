package app.betweenus.diary;

import org.json.JSONObject;

final class PlaceActions {
    private PlaceActions() {}
    static String addressLabel(String line, String feature) {
        String value = clean(line);
        return value.isEmpty() ? clean(feature) : value;
    }
    private static String clean(String text) {
        if (text == null) return "";
        String clean = text.trim();
        return clean.equalsIgnoreCase("null") ? "" : clean;
    }
    static boolean validPoint(double latitude, double longitude) {
        return Double.isFinite(latitude) && Double.isFinite(longitude) &&
                latitude >= -90 && latitude <= 90 && longitude >= -180 && longitude <= 180;
    }
    static boolean unlinked(DiaryModel model, String id) {
        if (id.isEmpty() || model.get("places", id) == null) return false;
        for (String group : new String[]{"dates", "plans", "wishes"})
            for (JSONObject record : model.list(group))
                if (id.equals(DiaryModel.str(record, "place"))) return false;
        return true;
    }
}
