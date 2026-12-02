package com.accelerator.components;

import com.accelerator.core.SmartElement;
import com.accelerator.driver.DriverManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.util.function.Function;

/**
 * Rich-text editors: contenteditable editors (Quill, ProseMirror/TipTap, CKEditor 5, Draft.js, Slate) and editors in
 * an iframe (TinyMCE, CKEditor 4). Point the element at the editable area, its container, or the iframe.
 * <pre>
 *   new RichTextEditor(page.description).setText("Workshop agenda attached");
 * </pre>
 * {@link #setText} types like a user, so the editor's own handlers run; {@link #setHtml} sets formatted content
 * directly.
 */
public class RichTextEditor {

    private final SmartElement editor;

    public RichTextEditor(SmartElement editor) {
        this.editor = editor;
    }

    /** Replaces the content with plain text, typed key by key. */
    public RichTextEditor setText(String text) {
        Allure.step("Type '" + text + "' into the editor '" + editor.name() + "'", () -> inEditor(area -> {
            area.click();
            Keys selectAll = System.getProperty("os.name", "").toLowerCase().contains("mac") ? Keys.COMMAND : Keys.CONTROL;
            area.sendKeys(Keys.chord(selectAll, "a"), Keys.DELETE);
            area.sendKeys(text);
            return null;
        }));
        return this;
    }

    /** Replaces the content with HTML and tells the editor its content changed. */
    public RichTextEditor setHtml(String html) {
        Allure.step("Set the HTML of the editor '" + editor.name() + "'", () -> inEditor(area -> {
            ((JavascriptExecutor) DriverManager.getDriver()).executeScript(
                    "arguments[0].innerHTML = arguments[1];"
                            + "arguments[0].dispatchEvent(new InputEvent('input', {bubbles: true}));", area, html);
            return null;
        }));
        return this;
    }

    public String getText() {
        return inEditor(area -> area.getText().trim());
    }

    public String getHtml() {
        return inEditor(area -> area.getDomProperty("innerHTML"));
    }

    /** Runs the action on the editable area, inside the editor's iframe if it has one. */
    private <T> T inEditor(Function<WebElement, T> action) {
        WebDriver driver = DriverManager.getDriver();
        WebElement el = editor.element();
        WebElement frame = el.getTagName().equalsIgnoreCase("iframe") ? el
                : el.findElements(By.tagName("iframe")).stream().findFirst().orElse(null);
        if (frame != null) {
            driver.switchTo().frame(frame);
            try {
                return action.apply(driver.findElement(By.tagName("body")));
            } finally {
                driver.switchTo().parentFrame();
            }
        }
        if (!"true".equals(el.getDomAttribute("contenteditable"))) {
            WebElement inner = el.findElements(By.cssSelector("[contenteditable=true], .ql-editor, .ProseMirror, textarea"))
                    .stream().findFirst().orElse(el);
            return action.apply(inner);
        }
        return action.apply(el);
    }
}
