package com.accelerator.components;

import com.accelerator.core.SmartElement;
import com.accelerator.driver.DriverManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Drag-and-drop upload areas ("Drop files here"), which have no file input to type a path into.
 * <pre>
 *   new FileDropZone(page.attachments).drop(Path.of("src/test/resources/files/agenda.pdf"));
 * </pre>
 * The files are put in a temporary file input (on a Grid they are sent to the node), then dropped on the area with
 * the same drag events a user's drop fires.
 */
public class FileDropZone {

    private static final String DROP = """
            const zone = arguments[0], input = arguments[1];
            const data = new DataTransfer();
            for (const f of input.files) data.items.add(f);
            for (const type of ['dragenter', 'dragover', 'drop']) {
              zone.dispatchEvent(new DragEvent(type, { bubbles: true, cancelable: true, dataTransfer: data }));
            }
            input.remove();
            return data.files.length;
            """;

    private final SmartElement zone;

    public FileDropZone(SmartElement zone) {
        this.zone = zone;
    }

    public void drop(Path... files) {
        for (Path f : files) {
            if (!Files.isRegularFile(f)) {
                throw new IllegalArgumentException("No file " + f.toAbsolutePath());
            }
        }
        String names = Arrays.stream(files).map(f -> f.getFileName().toString()).collect(Collectors.joining(", "));
        Allure.step("Drop " + names + " onto '" + zone.name() + "'", () -> {
            WebDriver driver = DriverManager.getDriver();
            JavascriptExecutor js = (JavascriptExecutor) driver;
            WebElement target = zone.element();
            WebElement input = (WebElement) js.executeScript(
                    "const i = document.createElement('input'); i.type = 'file'; i.multiple = true;"
                            + "i.style.cssText = 'position:fixed;left:0;top:0;width:1px;height:1px;opacity:0';"
                            + "document.body.appendChild(i); return i;");
            input.sendKeys(Arrays.stream(files).map(f -> f.toAbsolutePath().toString()).collect(Collectors.joining("\n")));
            Object dropped = js.executeScript(DROP, target, input);
            if (!(dropped instanceof Number n) || n.intValue() != files.length) {
                throw new IllegalStateException("Dropped " + dropped + " of " + files.length + " file(s) onto '" + zone.name() + "'");
            }
        });
    }
}
