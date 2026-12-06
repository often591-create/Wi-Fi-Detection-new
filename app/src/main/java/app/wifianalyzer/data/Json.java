package app.wifianalyzer.data;

import app.wifianalyzer.core.Finding;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Findings are stored by code and numbers, so saved reports show in whatever language the phone uses later. */
public final class Json {
    private Json() { }

    public static JSONArray findings(List<Finding> list) {
        JSONArray a = new JSONArray();
        for (Finding f : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("code", f.code.name());
                o.put("score", f.score);
                o.put("network", f.network);
                JSONArray args = new JSONArray();
                for (double d : f.args) args.put(Double.isNaN(d) || Double.isInfinite(d) ? -1 : d);
                o.put("args", args);
                a.put(o);
            } catch (JSONException ignored) {
            }
        }
        return a;
    }

    public static List<Finding> findings(JSONArray a) {
        List<Finding> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            try {
                Finding.Code code = Finding.Code.valueOf(o.getString("code"));
                JSONArray args = o.optJSONArray("args");
                double[] v = new double[args == null ? 0 : args.length()];
                for (int k = 0; k < v.length; k++) v[k] = args.optDouble(k, -1);
                out.add(new Finding(code, o.optInt("score"), o.optBoolean("network", true), v));
            } catch (IllegalArgumentException | JSONException ignored) {
                // a code from a newer version; skip it
            }
        }
        return out;
    }

    public static JSONObject parse(String s) {
        if (s == null || s.isEmpty() || s.charAt(0) != '{') return null;
        try {
            return new JSONObject(s);
        } catch (JSONException e) {
            return null;
        }
    }

    public static JSONObject obj() { return new JSONObject(); }

    /** put that never throws, for building summaries. */
    public static JSONObject put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v instanceof Double && (((Double) v).isNaN() || ((Double) v).isInfinite()) ? -1 : v);
        } catch (JSONException ignored) {
        }
        return o;
    }
}
