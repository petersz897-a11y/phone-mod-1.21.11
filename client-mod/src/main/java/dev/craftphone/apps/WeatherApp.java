package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.integrations.WeatherService;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Locale;

/** Real forecast from Open-Meteo for a city the user types. Nothing is shown until real data arrives. */
public final class WeatherApp extends PhoneApp {
    public static final class Prefs { public String city = ""; }
    private final JsonStore<Prefs> prefs = PhoneOS.get().store("weather", Prefs.class, Prefs::new);
    private final TextInput city = new TextInput(80, false).placeholder("City, e.g. London").onSubmit(this::load);
    private WeatherService.Forecast forecast;
    private String error;
    private boolean loading;

    @Override public void onOpen() {
        if (forecast == null && !prefs.get().city.isBlank()) { city.set(prefs.get().city); load(prefs.get().city); }
        else if (forecast != null && System.currentTimeMillis() - forecast.fetchedAt() > 15 * 60_000L) load(prefs.get().city);
    }

    private void load(String c) {
        if (c.isBlank() || loading) return;
        loading = true;
        error = null;
        WeatherService.forecast(c.strip()).whenComplete((f, e) -> MinecraftClient.getInstance().execute(() -> {
            loading = false;
            if (e != null) { error = BackendClient.message(e); return; }
            forecast = f;
            prefs.get().city = c.strip();
            prefs.save();
        }));
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Weather", null, forecast != null ? "Refresh" : null, () -> load(prefs.get().city));
        ui.input(new Rect(body.x() + 8, body.y(), body.w() - 16, 16), city);
        Rect c = new Rect(body.x(), body.y() + 22, body.w(), body.h() - 22);
        if (loading) { ui.centered("Loading...", c.cx(), c.cy(), ui.theme.muted()); return; }
        if (error != null) { AppHeader.empty(ui, c, "Could not load weather", error); return; }
        if (forecast == null) { AppHeader.empty(ui, c, "No city chosen", "Type a city and press Enter. Data: Open-Meteo."); return; }
        WeatherService.Forecast f = forecast;
        ui.centered(f.place().name() + (f.place().country().isEmpty() ? "" : ", " + f.place().country()), c.cx(), c.y() + 2, ui.theme.text());
        ui.scaledCentered(Math.round(f.temp()) + "°C", c.cx(), c.y() + 14, 3f, ui.theme.text());
        ui.centered(WeatherService.describe(f.code()) + "  -  wind " + Math.round(f.wind()) + " km/h", c.cx(), c.y() + 42, ui.theme.muted());
        int y = c.y() + 58;
        for (WeatherService.Day d : f.days()) {
            if (y + 18 > c.bottom() - 12) break;
            Rect r = new Rect(c.x() + 8, y, c.w() - 16, 16);
            Gfx.round(ui.ctx, r, 4, ui.theme.card());
            ui.text(LocalDate.parse(d.date()).getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH), r.x() + 6, r.y() + 4, ui.theme.text());
            ui.text(ui.trim(WeatherService.describe(d.code()), r.w() - 90), r.x() + 34, r.y() + 4, ui.theme.muted());
            ui.right(Math.round(d.min()) + "° / " + Math.round(d.max()) + "°", r.right() - 6, r.y() + 4, ui.theme.text());
            y += 18;
        }
        ui.muted("Weather data by Open-Meteo.com", c.x() + 8, c.bottom() - 10);
    }
}
