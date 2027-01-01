package xyz.zcraft.asteroid.contoller;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.microsoft.playwright.Route;
import io.javalin.http.Context;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templateresolver.FileTemplateResolver;
import xyz.zcraft.asteroid.exception.ApiException;
import xyz.zcraft.asteroid.network.ErrorCode;
import xyz.zcraft.asteroid.util.CosService;
import xyz.zcraft.asteroid.util.RequestUtil;
import xyz.zcraft.asteroid.util.TemplateRenderer;
import xyz.zcraft.image.HtmlRenderer;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/**
 * Renders operator-installed templates with caller-provided data, and sandboxed HTML cards.
 */
public final class TemplateController implements AutoCloseable {
    private static final int MAX_HTML_LENGTH = 200_000;
    private static final int DEFAULT_CARD_WIDTH = 600;
    private static final int MIN_CARD_WIDTH = 240;
    private static final int MAX_CARD_WIDTH = 1200;

    private final Path templates = Path.of("templates").toAbsolutePath().normalize();
    private final TemplateEngine engine = new TemplateEngine();
    private final CosService cos;
    private final HtmlRenderer renderer;
    private final HtmlRenderer sandboxRenderer;

    public TemplateController(CosService cos) {
        this.cos = cos;
        FileTemplateResolver resolver = new FileTemplateResolver();
        resolver.setPrefix(templates + "/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode("HTML");
        resolver.setCacheable(false);
        engine.setTemplateResolver(resolver);
        renderer = new HtmlRenderer(Integer.getInteger("asteroid.render.workers", 2),
                Integer.getInteger("asteroid.render.queueCapacity", 64),
                Integer.getInteger("asteroid.render.timeoutMillis", 30000),
                context -> context.route("http://local-asset/**", route -> {
                    try {
                        Path assets = templates.resolve("assets").toRealPath();
                        Path asset = assets.resolve(URI.create(route.request().url()).getPath().substring(1)).toRealPath();
                        if (!asset.startsWith(assets)) {
                            route.abort();
                            return;
                        }
                        route.fulfill(new Route.FulfillOptions().setPath(asset));
                    } catch (Exception e) {
                        route.abort();
                    }
                }));
        sandboxRenderer = new HtmlRenderer(
                1,
                16,
                Integer.getInteger("asteroid.render.timeoutMillis", 20000),
                context -> context.route("**/*", route -> {
                    String url = route.request().url();
                    if (url.startsWith("http://asteroid-assets/")) {
                        byte[] asset = TemplateRenderer.bundledAsset(url.substring("http://asteroid-assets/".length()));
                        if (asset != null) {
                            route.fulfill(new Route.FulfillOptions()
                                    .setContentType("application/javascript")
                                    .setBodyBytes(asset));
                            return;
                        }
                    }
                    if (url.startsWith("data:") || url.equals("about:blank")) {
                        route.resume();
                        return;
                    }
                    route.abort();
                })
        );
    }

    public void render(Context ctx) {
        String name = ctx.pathParam("templateName");
        if (!name.matches("[a-zA-Z0-9_-]+")) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Invalid template name");
        }
        if (!Files.isRegularFile(templates.resolve(name + ".html"))) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Template not found");
        }
        Map<String, Object> variables;
        try {
            variables = new Gson().fromJson(ctx.body(), new TypeToken<Map<String, Object>>() {
            }.getType());
            if (variables == null) {
                throw new IllegalArgumentException("Missing template data");
            }
        } catch (RuntimeException e) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Expected a JSON object");
        }
        var data = new org.thymeleaf.context.Context();
        data.setVariables(variables);
        CompletableFuture<Void> future;
        try {
            future = CompletableFuture.supplyAsync(() ->
                            renderer.screenshot(engine.process(name, data)), renderer.executor())
                    .thenAccept(bytes -> ctx.contentType("image/png").result(bytes));
        } catch (RejectedExecutionException e) {
            throw new ApiException(ErrorCode.FETCH_FAILED, "Renderer busy");
        }
        ctx.future(() -> future);
    }

    public void renderHtml(Context ctx) {
        JsonObject body;
        try {
            body = JsonParser.parseString(ctx.body()).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Expected a JSON object");
        }
        if (body == null || !body.has("html") || !body.get("html").isJsonPrimitive()) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Missing html");
        }
        String html = body.get("html").getAsString();
        if (html.isBlank() || html.length() > MAX_HTML_LENGTH) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "HTML must be non-blank and at most " + MAX_HTML_LENGTH + " chars");
        }
        int width = DEFAULT_CARD_WIDTH;
        if (body.has("width") && !body.get("width").isJsonNull()) {
            try {
                width = body.get("width").getAsInt();
            } catch (RuntimeException e) {
                throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Invalid width");
            }
            if (width < MIN_CARD_WIDTH || width > MAX_CARD_WIDTH) {
                throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT,
                        "width must be between " + MIN_CARD_WIDTH + " and " + MAX_CARD_WIDTH);
            }
        }

        // Prepend default body width so ECharts / layout initialize at the target width while still allowing CSS override.
        String document = "<style>html,body{margin:0;padding:0;box-sizing:border-box;}body{width:" + width + "px;}</style>\n" + html;
        CompletableFuture<Void> future;
        try {
            future = sandboxRenderer.render(document)
                    .thenApply(cos::uploadImage)
                    .thenAccept(uploaded -> RequestUtil.putResult(ctx, uploaded));
        } catch (RejectedExecutionException e) {
            throw new ApiException(ErrorCode.FETCH_FAILED, "Renderer busy");
        }
        ctx.future(() -> future);
    }

    @Override
    public void close() {
        try {
            renderer.close();
        } finally {
            sandboxRenderer.close();
        }
    }
}
