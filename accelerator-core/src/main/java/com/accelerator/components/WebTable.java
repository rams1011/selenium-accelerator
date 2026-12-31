package com.accelerator.components;

import com.accelerator.element.Waits;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Generic HTML table handler: read headers, rows as maps, find a row by column value,
 * click something inside a matching row. Works with any standard &lt;table&gt;.
 */
public class WebTable {

    private final java.util.function.Supplier<WebElement> table;

    public WebTable(By tableLocator) {
        this.table = () -> Waits.visible(tableLocator);
    }

    /** The table a page file names (its frame, fallbacks and healing included). */
    public WebTable(com.accelerator.element.PageElement table) {
        this.table = () -> table.waitUntilVisible().element();
    }

    private WebElement table() {
        return table.get();
    }

    public List<String> headers() {
        List<String> headers = new ArrayList<>();
        for (WebElement th : table().findElements(By.cssSelector("thead th, tr:first-child th"))) {
            headers.add(th.getText().trim());
        }
        return headers;
    }

    public int rowCount() {
        return bodyRows().size();
    }

    /** All rows as header -> cell text. */
    public List<Map<String, String>> rows() {
        List<String> headers = headers();
        List<Map<String, String>> result = new ArrayList<>();
        for (WebElement row : bodyRows()) {
            List<WebElement> cells = row.findElements(By.tagName("td"));
            Map<String, String> map = new LinkedHashMap<>();
            for (int i = 0; i < cells.size() && i < headers.size(); i++) {
                map.put(headers.get(i), cells.get(i).getText().trim());
            }
            result.add(map);
        }
        return result;
    }

    public List<String> columnValues(String header) {
        return rows().stream().map(r -> r.get(header)).toList();
    }

    public Optional<Map<String, String>> findRow(String header, String value) {
        return rows().stream().filter(r -> value.equals(r.get(header))).findFirst();
    }

    public String cell(String matchHeader, String matchValue, String targetHeader) {
        return findRow(matchHeader, matchValue)
                .map(r -> r.get(targetHeader))
                .orElseThrow(() -> new IllegalArgumentException(
                        "No row where '" + matchHeader + "' = '" + matchValue + "'"));
    }

    /** Clicks an element inside the row whose column matches, e.g. an "edit" link. */
    public void clickInRow(String matchHeader, String matchValue, By inner) {
        int col = headers().indexOf(matchHeader);
        if (col < 0) {
            throw new IllegalArgumentException("Unknown column: " + matchHeader);
        }
        for (WebElement row : bodyRows()) {
            List<WebElement> cells = row.findElements(By.tagName("td"));
            if (cells.size() > col && matchValue.equals(cells.get(col).getText().trim())) {
                com.accelerator.element.Actionability.click(row.findElement(inner), inner + " in the row with " + matchHeader
                        + " '" + matchValue + "'");
                return;
            }
        }
        throw new IllegalArgumentException("No row where '" + matchHeader + "' = '" + matchValue + "'");
    }

    private List<WebElement> bodyRows() {
        List<WebElement> rows = table().findElements(By.cssSelector("tbody tr"));
        return rows.isEmpty() ? table().findElements(By.cssSelector("tr:has(td)")) : rows;
    }
}
