package com.accelerator.components;

import com.accelerator.config.ConfigManager;
import com.accelerator.element.PageElement;
import com.accelerator.element.Verify;
import com.accelerator.element.Waits;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.WebElement;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;

/**
 * Date fields: native date inputs, text inputs with a format, and calendar pop-ups.
 * <pre>
 *   new DatePicker(page.departOn).set(LocalDate.of(2027, 3, 14));         // types or sets the date
 *   new DatePicker(page.checkIn).pick(LocalDate.of(2027, 3, 14));        // read-only field: uses the calendar
 * </pre>
 * {@link #set} sets a native {@code <input type=date>} directly; other fields get the date typed in
 * {@code date.format} (default {@code dd/MM/yyyy}), then Escape closes a pop-up. {@link #pick} opens the calendar,
 * moves month by month until the heading shows the right month, and clicks the day. The calendar locators fit
 * common libraries; pass {@link Calendar} for others.
 */
public class DatePicker {

    /**
     * How to find the parts of a calendar pop-up. {@code dayXpath} is relative to the pop-up, with {@code %d} for
     * the day number; {@code monthFormat} reads the heading, e.g. "MMMM yyyy" for "March 2027".
     */
    public record Calendar(By popup, By heading, By next, By previous, String dayXpath, String monthFormat) {

        public static Calendar defaults() {
            return new Calendar(
                    By.cssSelector("[role=dialog].calendar, .datepicker, .react-datepicker, .flatpickr-calendar.open, "
                            + ".mat-calendar, .ui-datepicker, [role=dialog][aria-label*=calendar i], .calendar-popup"),
                    By.cssSelector("[aria-live], .react-datepicker__current-month, .flatpickr-current-month, "
                            + ".ui-datepicker-title, .mat-calendar-period-button, .calendar-heading"),
                    By.cssSelector("[aria-label*=next i], .react-datepicker__navigation--next, .flatpickr-next-month, "
                            + ".ui-datepicker-next, .mat-calendar-next-button"),
                    By.cssSelector("[aria-label*=prev i], .react-datepicker__navigation--previous, .flatpickr-prev-month, "
                            + ".ui-datepicker-prev, .mat-calendar-previous-button"),
                    ".//*[(self::button or self::td or self::a or @role='gridcell' or @role='button') and normalize-space()='%d'"
                            + " and not(contains(@class,'outside')) and not(contains(@class,'other-month'))"
                            + " and not(contains(@class,'disabled')) and not(@aria-disabled='true')]",
                    "MMMM yyyy");
        }
    }

    private final PageElement field;
    private final Calendar calendar;

    public DatePicker(PageElement field) {
        this(field, Calendar.defaults());
    }

    public DatePicker(PageElement field, Calendar calendar) {
        this.field = field;
        this.calendar = calendar;
    }

    /** Sets the date: directly in a native date input, typed in {@code date.format} otherwise. */
    public DatePicker set(LocalDate date) {
        if ("date".equalsIgnoreCase(field.attribute("type"))) {
            field.fill(date.toString());
            return this;
        }
        String text = date.format(formatter());
        Allure.step("Type the date " + text + " into '" + field.name() + "'", () -> {
            field.fill(text);
            field.press(Keys.ESCAPE);   // close a pop-up that opened on focus
            field.shouldHaveValue(text);
        });
        return this;
    }

    /** Picks the date in the field's calendar pop-up (for read-only fields). */
    public DatePicker pick(LocalDate date) {
        Allure.step("Pick " + date + " in the calendar of '" + field.name() + "'", () -> {
            field.click();
            WebElement popup = Waits.visible(calendar.popup());
            YearMonth target = YearMonth.from(date);
            for (int i = 0; i < 240; i++) {
                YearMonth shown = shownMonth(popup);
                if (shown.equals(target)) {
                    break;
                }
                By move = shown.isBefore(target) ? calendar.next() : calendar.previous();
                com.accelerator.element.Actionability.click(visible(popup, move), "the calendar's " + (shown.isBefore(target) ? "next" : "previous") + " button");
                Waits.until(d -> !shownMonth(popup).equals(shown));
            }
            By day = By.xpath(String.format(calendar.dayXpath(), date.getDayOfMonth()));
            com.accelerator.element.Actionability.click(visible(popup, day), "day " + date.getDayOfMonth());
        });
        return this;
    }

    /** The field's value as a date ({@code date.format}, or ISO for native inputs); null if empty. */
    public LocalDate get() {
        String v = field.value();
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            return LocalDate.parse(v, formatter());
        }
    }

    private YearMonth shownMonth(WebElement popup) {
        String text = visible(popup, calendar.heading()).getText().trim().replaceAll("\\s+", " ");
        DateTimeFormatter f = DateTimeFormatter.ofPattern(calendar.monthFormat(), locale());
        try {
            return YearMonth.parse(text, f);
        } catch (DateTimeParseException e) {
            throw new IllegalStateException("Calendar heading '" + text + "' doesn't match '" + calendar.monthFormat()
                    + "': pass a DatePicker.Calendar with the right monthFormat", e);
        }
    }

    private static WebElement visible(SearchContext root, By by) {
        List<WebElement> found = root.findElements(by).stream().filter(WebElement::isDisplayed).toList();
        if (found.isEmpty()) {
            throw new org.openqa.selenium.NoSuchElementException("Not in the calendar: " + by);
        }
        return found.get(0);
    }

    private static DateTimeFormatter formatter() {
        return DateTimeFormatter.ofPattern(ConfigManager.get("date.format", "dd/MM/yyyy"), locale());
    }

    private static Locale locale() {
        return Locale.forLanguageTag(ConfigManager.get("date.locale", "en"));
    }
}
