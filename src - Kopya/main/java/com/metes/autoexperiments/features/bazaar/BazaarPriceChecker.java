package com.metes.autoexperiments.features.bazaar;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.metes.autoexperiments.config.Config;
import com.metes.autoexperiments.mixin.AbstractContainerScreenAccessor;
import com.metes.autoexperiments.mixin.ScreenAccessor;
import com.metes.autoexperiments.util.ItemUtils;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fetches Hypixel Bazaar prices, renders Mithril Plate profit & EDB info boxes,
 * and attaches 2-step confirmed automation buttons on Bazaar screens.
 */
public class BazaarPriceChecker {
    public static final BazaarPriceChecker INSTANCE = new BazaarPriceChecker();

    private static final String BAZAAR_API = "https://api.hypixel.net/skyblock/bazaar";
    private static final DecimalFormat PRICE_FORMAT = new DecimalFormat("#,##0.0");

    private static final String ENCHANTED_IRON_BLOCK = "ENCHANTED_IRON_BLOCK";
    private static final String REFINED_TITANIUM = "REFINED_TITANIUM";
    private static final String GOLDEN_PLATE = "GOLDEN_PLATE";
    private static final String REFINED_MITHRIL = "REFINED_MITHRIL";
    private static final String MITHRIL_PLATE = "MITHRIL_PLATE";
    private static final String ENCHANTED_DIAMOND_BLOCK = "ENCHANTED_DIAMOND_BLOCK";

    private static final long CACHE_DURATION = 60_000L;
    private static final long CONFIRM_TIMEOUT = 3_000L;

    private final Map<String, Double> buyPrices = new ConcurrentHashMap<>();
    private final Map<String, Double> sellPrices = new ConcurrentHashMap<>();
    private volatile long lastFetchTime = 0L;
    private volatile boolean fetching = false;
    private volatile String statusMessage = "";

    private double mithrilPlateCost = 0.0;
    private double enchDiamondBlockInstaSell = 0.0;
    private double enchDiamondBlockInstaBuy = 0.0;

    private ContainerScreen activeBazaarScreen = null;
    private Button buyMaterialsBtn;
    private Button placeOrderBtn;
    private EditBox quantityField;
    private String lastQuantityText = "5";

    private boolean buyMaterialsConfirm = false;
    private boolean placeOrderConfirm = false;
    private long confirmResetTime = 0L;

    public void onInitScreen(ContainerScreen screen) {
        if (!Config.INSTANCE.getBazaarTrackerEnabled()) {
            clearScreenWidgets();
            return;
        }

        String title = ItemUtils.getCleanScreenTitle(screen);
        if (!title.contains("Bazaar")) {
            clearScreenWidgets();
            return;
        }

        activeBazaarScreen = screen;

        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int guiLeft = accessor.getLeftPos();
        int guiTop = accessor.getTopPos();
        int guiWidth = accessor.getImageWidth();

        int leftBoxWidth = 165;
        int leftX = Math.max(5, guiLeft - leftBoxWidth - 10);
        int leftBtnY = guiTop + 62 + 8 + 45 + 10;

        Minecraft mc = Minecraft.getInstance();
        ScreenAccessor screenAccessor = (ScreenAccessor) screen;

        quantityField = new EditBox(mc.font, leftX, leftBtnY, 58, 18, Component.literal("Quantity"));
        quantityField.setMaxLength(20);
        quantityField.setValue(lastQuantityText);
        quantityField.setResponder(val -> lastQuantityText = val);
        screenAccessor.invokeAddRenderableWidget(quantityField);

        buyMaterialsBtn = Button.builder(
                Component.literal("§aBuy MP Materials"),
                btn -> onBuyMaterialsPressed()
        ).bounds(leftX + 62, leftBtnY - 1, 103, 20).build();
        screenAccessor.invokeAddRenderableWidget(buyMaterialsBtn);

        int rightBoxWidth = 175;
        int rightX = guiLeft + guiWidth + 10;
        int rightBtnY = guiTop + 48 + 10;

        placeOrderBtn = Button.builder(
                Component.literal("§bPlace EDB Order (2440)"),
                btn -> onPlaceOrderPressed()
        ).bounds(rightX, rightBtnY, rightBoxWidth, 20).build();
        screenAccessor.invokeAddRenderableWidget(placeOrderBtn);

        buyMaterialsConfirm = false;
        placeOrderConfirm = false;
    }

    private void clearScreenWidgets() {
        activeBazaarScreen = null;
        buyMaterialsBtn = null;
        placeOrderBtn = null;
        quantityField = null;
        buyMaterialsConfirm = false;
        placeOrderConfirm = false;
    }

    public boolean handleKeyPressed(ContainerScreen screen, KeyEvent event) {
        if (!Config.INSTANCE.getBazaarTrackerEnabled() || screen != activeBazaarScreen) {
            return false;
        }
        if (quantityField == null || !quantityField.isFocused()) {
            return false;
        }
        if (event.key() == InputConstants.KEY_ESCAPE) {
            return false;
        }
        quantityField.keyPressed(event);
        return true;
    }

    private void onBuyMaterialsPressed() {
        if (!buyMaterialsConfirm) {
            buyMaterialsConfirm = true;
            confirmResetTime = System.currentTimeMillis();
            if (buyMaterialsBtn != null) {
                buyMaterialsBtn.setMessage(Component.literal("§cConfirm?"));
            }
        } else {
            buyMaterialsConfirm = false;
            if (buyMaterialsBtn != null) {
                buyMaterialsBtn.setMessage(Component.literal("§aBuy MP Materials"));
            }
            executeBuyMaterials();
        }
    }

    private void onPlaceOrderPressed() {
        if (!placeOrderConfirm) {
            placeOrderConfirm = true;
            confirmResetTime = System.currentTimeMillis();
            if (placeOrderBtn != null) {
                placeOrderBtn.setMessage(Component.literal("§cConfirm? (2440 EDB)"));
            }
        } else {
            placeOrderConfirm = false;
            if (placeOrderBtn != null) {
                placeOrderBtn.setMessage(Component.literal("§bPlace EDB Order (2440)"));
            }
            BazaarAutomation.INSTANCE.startPlaceOrder(2440);
        }
    }

    public void onRenderBackground(ContainerScreen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (!Config.INSTANCE.getBazaarTrackerEnabled()) {
            return;
        }
        String name = ItemUtils.getCleanScreenTitle(screen);
        if (!name.contains("Bazaar")) {
            return;
        }

        if (System.currentTimeMillis() - confirmResetTime > CONFIRM_TIMEOUT) {
            if (buyMaterialsConfirm) {
                buyMaterialsConfirm = false;
                if (buyMaterialsBtn != null) {
                    buyMaterialsBtn.setMessage(Component.literal("§aBuy MP Materials"));
                }
            }
            if (placeOrderConfirm) {
                placeOrderConfirm = false;
                if (placeOrderBtn != null) {
                    placeOrderBtn.setMessage(Component.literal("§bPlace EDB Order (2440)"));
                }
            }
        }

        if (System.currentTimeMillis() - lastFetchTime > CACHE_DURATION && !fetching) {
            fetchPrices();
        }

        Minecraft mc = Minecraft.getInstance();
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int guiLeft = accessor.getLeftPos();
        int guiTop = accessor.getTopPos();
        int guiWidth = accessor.getImageWidth();

        // === LEFT SIDE: Mithril Plate ===
        int leftBoxWidth = 165;
        int leftX = Math.max(5, guiLeft - leftBoxWidth - 10);

        int box1Y = guiTop;
        int box1Height = 62;
        ItemUtils.drawBox(graphics, leftX, box1Y, leftBoxWidth, box1Height);
        graphics.text(mc.font, "§6§lMithril Plate Cost", leftX + 5, box1Y + 5, 0xFFFFAA00, true);

        if (fetching) {
            graphics.text(mc.font, "§eFetching...", leftX + 5, box1Y + 20, 0xFFFFFF55, true);
        } else if (!statusMessage.isEmpty()) {
            graphics.text(mc.font, "§c" + statusMessage, leftX + 5, box1Y + 20, 0xFFFF5555, true);
        } else {
            double eib = buyPrices.getOrDefault(ENCHANTED_IRON_BLOCK, 0.0);
            double rt = buyPrices.getOrDefault(REFINED_TITANIUM, 0.0);
            double gp = buyPrices.getOrDefault(GOLDEN_PLATE, 0.0);
            double rm = buyPrices.getOrDefault(REFINED_MITHRIL, 0.0);

            String priceStr = String.format("§fEIB:§a%s §f+RT:§a%s",
                    PRICE_FORMAT.format(eib), PRICE_FORMAT.format(rt));
            graphics.text(mc.font, priceStr, leftX + 5, box1Y + 18, 0xFFFFFFFF, true);

            String priceStr2 = String.format("§fGP:§a%s §f+5xRM:§a%s",
                    PRICE_FORMAT.format(gp), PRICE_FORMAT.format(rm * 5));
            graphics.text(mc.font, priceStr2, leftX + 5, box1Y + 30, 0xFFFFFFFF, true);

            mithrilPlateCost = eib + rt + gp + (rm * 5);
            String totalStr = "§e§lTotal: §a§l" + PRICE_FORMAT.format(mithrilPlateCost);
            graphics.text(mc.font, totalStr, leftX + 5, box1Y + 44, 0xFFFFFFFF, true);
        }

        // Box 2: Profit
        int box2Y = box1Y + box1Height + 8;
        int box2Height = 45;
        if (!fetching && statusMessage.isEmpty()) {
            ItemUtils.drawBox(graphics, leftX, box2Y, leftBoxWidth, box2Height);
            graphics.text(mc.font, "§b§lMithril Plate Profit", leftX + 5, box2Y + 5, 0xFF55FFFF, true);

            double mithrilPlateSellPrice = sellPrices.getOrDefault(MITHRIL_PLATE, 0.0);
            double mithrilPlateBuyPrice = buyPrices.getOrDefault(MITHRIL_PLATE, 0.0);

            double instaSellProfit = mithrilPlateSellPrice - mithrilPlateCost;
            String sellColor = instaSellProfit >= 0 ? "§a" : "§c";
            graphics.text(mc.font,
                    "§fInsta-Sell: " + sellColor + PRICE_FORMAT.format(instaSellProfit),
                    leftX + 5, box2Y + 18, 0xFFFFFFFF, true);

            double sellOrderProfit = mithrilPlateBuyPrice - mithrilPlateCost;
            String buyColor = sellOrderProfit >= 0 ? "§a" : "§c";
            graphics.text(mc.font,
                    "§fSell Order: " + buyColor + PRICE_FORMAT.format(sellOrderProfit),
                    leftX + 5, box2Y + 30, 0xFFFFFFFF, true);
        }

        // === RIGHT SIDE: Enchanted Diamond Block ===
        int rightBoxWidth = 175;
        int rightX = guiLeft + guiWidth + 10;
        int box3Y = guiTop;
        int box3Height = 48;
        if (!fetching && statusMessage.isEmpty()) {
            ItemUtils.drawBox(graphics, rightX, box3Y, rightBoxWidth, box3Height);
            enchDiamondBlockInstaSell = sellPrices.getOrDefault(ENCHANTED_DIAMOND_BLOCK, 0.0);
            enchDiamondBlockInstaBuy = buyPrices.getOrDefault(ENCHANTED_DIAMOND_BLOCK, 0.0);
            graphics.text(mc.font, "§d§lEnchanted Diamond Block", rightX + 5, box3Y + 5, 0xFFFF55FF, true);
            graphics.text(mc.font, "§fInsta-Buy: §c" + PRICE_FORMAT.format(enchDiamondBlockInstaBuy),
                    rightX + 5, box3Y + 18, 0xFFFFFFFF, true);
            graphics.text(mc.font, "§fInsta-Sell: §a" + PRICE_FORMAT.format(enchDiamondBlockInstaSell),
                    rightX + 5, box3Y + 30, 0xFFFFFFFF, true);
        }
    }

    private void executeBuyMaterials() {
        String input = quantityField != null ? quantityField.getValue() : lastQuantityText;
        int quantity = evaluateExpression(input);
        if (quantity <= 0) {
            ItemUtils.sendChat("§c[Bazaar] Invalid quantity: " + input);
            return;
        }
        BazaarAutomation.INSTANCE.startBuyMaterials(quantity);
    }

    /**
     * Pure-Java arithmetic evaluator (+, -, *, /, parentheses, decimals) replacing removed JDK Nashorn.
     */
    private int evaluateExpression(String expr) {
        if (expr == null || expr.trim().isEmpty()) {
            return 0;
        }
        try {
            double result = new ExprParser(expr).parse();
            if (Double.isNaN(result) || Double.isInfinite(result)) {
                return -1;
            }
            return (int) Math.floor(result);
        } catch (Exception e) {
            return -1;
        }
    }

    private void fetchPrices() {
        fetching = true;
        statusMessage = "";

        Thread thread = new Thread(() -> {
            HttpURLConnection conn = null;
            boolean succeeded = false;
            try {
                conn = (HttpURLConnection) URI.create(BAZAAR_API).toURL().openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);

                int code = conn.getResponseCode();
                if (code == 200) {
                    try (InputStreamReader reader = new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)) {
                        JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                        if (json.has("success") && json.get("success").getAsBoolean()) {
                            JsonObject products = json.getAsJsonObject("products");

                            buyPrices.put(ENCHANTED_IRON_BLOCK, getPrice(products, ENCHANTED_IRON_BLOCK, "buyPrice"));
                            buyPrices.put(REFINED_TITANIUM, getPrice(products, REFINED_TITANIUM, "buyPrice"));
                            buyPrices.put(GOLDEN_PLATE, getPrice(products, GOLDEN_PLATE, "buyPrice"));
                            buyPrices.put(REFINED_MITHRIL, getPrice(products, REFINED_MITHRIL, "buyPrice"));

                            buyPrices.put(MITHRIL_PLATE, getPrice(products, MITHRIL_PLATE, "buyPrice"));
                            sellPrices.put(MITHRIL_PLATE, getPrice(products, MITHRIL_PLATE, "sellPrice"));

                            buyPrices.put(ENCHANTED_DIAMOND_BLOCK, getPrice(products, ENCHANTED_DIAMOND_BLOCK, "buyPrice"));
                            sellPrices.put(ENCHANTED_DIAMOND_BLOCK, getPrice(products, ENCHANTED_DIAMOND_BLOCK, "sellPrice"));

                            lastFetchTime = System.currentTimeMillis();
                            succeeded = true;
                        } else {
                            statusMessage = "API error";
                        }
                    }
                } else {
                    statusMessage = "HTTP " + code;
                }
            } catch (Exception e) {
                statusMessage = "Fetch failed";
            } finally {
                if (!succeeded) {
                    // Retry after 15 seconds on failure instead of spamming requests every render frame
                    lastFetchTime = System.currentTimeMillis() - CACHE_DURATION + 15_000L;
                }
                if (conn != null) {
                    conn.disconnect();
                }
                fetching = false;
            }
        }, "AutoExperiments-BazaarFetch");
        thread.setDaemon(true);
        thread.start();
    }

    private static double getPrice(JsonObject products, String itemId, String priceType) {
        try {
            if (products.has(itemId)) {
                JsonObject item = products.getAsJsonObject(itemId);
                if (item != null && item.has("quick_status")) {
                    JsonObject quickStatus = item.getAsJsonObject("quick_status");
                    if (quickStatus != null && quickStatus.has(priceType)) {
                        return quickStatus.get(priceType).getAsDouble();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return 0.0;
    }

    public double getMithrilPlateCost() {
        return mithrilPlateCost;
    }

    public double getEnchDiamondBlockInstaSell() {
        return enchDiamondBlockInstaSell;
    }

    public double getEnchDiamondBlockInstaBuy() {
        return enchDiamondBlockInstaBuy;
    }

    private static final class ExprParser {
        private final String input;
        private int pos = -1;
        private int ch;

        ExprParser(String input) {
            this.input = input;
        }

        void nextChar() {
            ch = (++pos < input.length()) ? input.charAt(pos) : -1;
        }

        boolean eat(int charToEat) {
            while (ch == ' ') {
                nextChar();
            }
            if (ch == charToEat) {
                nextChar();
                return true;
            }
            return false;
        }

        double parse() {
            nextChar();
            double x = parseExpression();
            while (ch == ' ') {
                nextChar();
            }
            if (pos < input.length()) {
                throw new RuntimeException("Unexpected character: " + (char) ch);
            }
            return x;
        }

        double parseExpression() {
            double x = parseTerm();
            while (true) {
                if (eat('+')) {
                    x += parseTerm();
                } else if (eat('-')) {
                    x -= parseTerm();
                } else {
                    return x;
                }
            }
        }

        double parseTerm() {
            double x = parseFactor();
            while (true) {
                if (eat('*')) {
                    x *= parseFactor();
                } else if (eat('/')) {
                    double d = parseFactor();
                    if (d == 0.0) {
                        throw new ArithmeticException("Divide by zero");
                    }
                    x /= d;
                } else {
                    return x;
                }
            }
        }

        double parseFactor() {
            if (eat('+')) {
                return parseFactor();
            }
            if (eat('-')) {
                return -parseFactor();
            }

            double x;
            int startPos = this.pos;
            if (eat('(')) {
                x = parseExpression();
                if (!eat(')')) {
                    throw new RuntimeException("Missing closing parenthesis");
                }
            } else if ((ch >= '0' && ch <= '9') || ch == '.') {
                while ((ch >= '0' && ch <= '9') || ch == '.') {
                    nextChar();
                }
                x = Double.parseDouble(input.substring(startPos, this.pos));
            } else {
                throw new RuntimeException("Unexpected character: " + (char) ch);
            }
            return x;
        }
    }
}
