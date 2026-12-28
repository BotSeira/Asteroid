package xyz.zcraft.asteroid.contoller;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import io.javalin.http.Context;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import xyz.zcraft.asteroid.exception.ApiException;
import xyz.zcraft.asteroid.network.ErrorCode;
import xyz.zcraft.asteroid.util.TemplateRenderer;
import xyz.zcraft.asteroid.util.VersionInfo;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import static xyz.zcraft.asteroid.util.RequestUtil.putResult;
import static xyz.zcraft.asteroid.util.RequestUtil.requireString;

public class MiscController {
    private final static Logger LOG = LogManager.getLogger(MiscController.class);
    private final static Gson GSON = new Gson();
    private final TemplateRenderer renderer;

    public MiscController(TemplateRenderer renderer) {
        this.renderer = renderer;
    }

    public void serverStatus(Context ctx) {
        putResult(ctx, Map.of("version", VersionInfo.getVersion()));
    }

    public void nbnhhsh(Context ctx) {
        final String text = requireString(ctx, "text");

        try {
            final var request = HttpRequest.newBuilder()
                    .uri(URI.create("https://lab.magiconch.com/api/nbnhhsh/guess"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of("text", text))))
                    .build();

            try (final var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
                final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

                final JsonArray data = JsonParser.parseString(response.body()).getAsJsonArray();

                putResult(ctx, GSON.toJsonTree(Map.of("result", data)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.error("Interrupted while processing nbnhhsh request", e);
            throw new ApiException(ErrorCode.FETCH_FAILED, "Failed to query text");
        } catch (Exception e) {
            LOG.error("Error occurred while processing nbnhhsh request", e);
            throw new ApiException(ErrorCode.FETCH_FAILED, "Failed to query text");
        }
    }

    public void burningText(@NotNull Context ctx) {
        final String text = requireString(ctx, "text");

        ctx.future(() -> renderer.renderGif(
                        "burning-text",
                        new org.thymeleaf.context.Context(null, Map.of("text", text)),
                        20, 20
                )
                .thenAccept(bytes -> ctx.contentType("image/gif").result(bytes)));

    }
}
