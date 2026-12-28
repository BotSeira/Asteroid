package xyz.zcraft.asteroid.gacha;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import xyz.zcraft.asteroid.gacha.data.market.Guide;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public final class GachaMarketStore {
    private final String url;

    public GachaMarketStore(String path) {
        try {
            Path file = Path.of(path).toAbsolutePath();
            Files.createDirectories(file.getParent());
            url = "jdbc:sqlite:" + file;
            try (var c = open(); var s = c.createStatement()) {
                s.execute("PRAGMA journal_mode=WAL");
                s.execute("CREATE TABLE IF NOT EXISTS market_snapshot(item TEXT NOT NULL, time INTEGER NOT NULL, guide TEXT NOT NULL, distribution TEXT NOT NULL, PRIMARY KEY(item,time))");
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot initialize market database", e);
        }
    }

    private Connection open() throws SQLException {
        var c = DriverManager.getConnection(url);
        try (var s = c.createStatement()) {
            s.execute("PRAGMA busy_timeout=5000");
        }
        return c;
    }

    private static final Gson GSON = new Gson();

    public void save(String item, Guide guide, JsonArray distribution) {
        try (var c = open(); var s = c.prepareStatement("INSERT OR REPLACE INTO market_snapshot VALUES(?,?,?,?)")) {
            s.setString(1, item);
            s.setLong(2, System.currentTimeMillis());
            s.setString(3, guide == null ? "{}" : GSON.toJson(guide));
            s.setString(4, distribution.toString());
            s.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save market snapshot", e);
        }
    }

    public JsonArray history(String item, long since) {
        return history(item, since, Long.MAX_VALUE);
    }

    public JsonArray history(String item, long since, long until) {
        var result = new JsonArray();
        try (var c = open(); var s = c.prepareStatement("SELECT time,guide,distribution FROM market_snapshot WHERE item=? AND time>=? AND time<=? ORDER BY time")) {
            s.setString(1, item);
            s.setLong(2, since);
            s.setLong(3, until);
            try (var r = s.executeQuery()) {
                String latestDistribution = "[]";
                while (r.next()) {
                    var parsed = JsonParser.parseString(r.getString(2));
                    var row = (parsed != null && parsed.isJsonObject()) ? parsed.getAsJsonObject() : new com.google.gson.JsonObject();
                    row.addProperty("time", r.getLong(1));
                    latestDistribution = r.getString(3);
                    result.add(row);
                }
                if (!result.isEmpty())
                    result.get(result.size() - 1).getAsJsonObject().add("distribution", JsonParser.parseString(latestDistribution));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read market snapshots", e);
        }
        return result;
    }
}
