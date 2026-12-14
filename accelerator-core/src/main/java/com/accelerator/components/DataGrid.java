package com.accelerator.components;

import com.accelerator.core.PageElement;
import com.accelerator.driver.DriverManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebElement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Data grids built with ARIA roles: AG Grid, MUI DataGrid, Kendo, and any {@code role=grid} or {@code role=treegrid}.
 * Grids usually render only the rows on screen; {@link #findRow} scrolls through the grid until it finds the row.
 * <pre>
 *   DataGrid orders = new DataGrid(page.ordersGrid);
 *   Map&lt;String, String&gt; row = orders.findRow("Order", "TR-2026-00123").orElseThrow();
 *   orders.clickInRow("Order", "TR-2026-00123", By.cssSelector("button.edit"));
 * </pre>
 * Columns are matched by header text, using {@code aria-colindex} (or {@code col-id}) to pair cells with headers.
 * Columns hidden by horizontal scrolling are not read.
 */
public class DataGrid {

    private static final By HEADERS = By.cssSelector("[role=columnheader]");
    private static final By ROWS = By.cssSelector("[role=row]");
    private static final By CELLS = By.cssSelector("[role=gridcell], [role=cell]");
    /** The element that scrolls the rows: AG Grid's viewport, MUI's virtual scroller, or the grid itself. */
    private static final String SCROLLER = ".ag-body-viewport, .ag-center-cols-viewport, .MuiDataGrid-virtualScroller, "
            + ".k-grid-content, [data-grid-scroller]";

    private final PageElement grid;

    public DataGrid(PageElement grid) {
        this.grid = grid;
    }

    public List<String> headers() {
        return grid.element().findElements(HEADERS).stream().map(h -> h.getText().trim()).toList();
    }

    /** Total rows: aria-rowcount minus header rows if the grid declares it, otherwise the rows rendered now. */
    public int rowCount() {
        WebElement root = grid.element();
        String declared = root.getDomAttribute("aria-rowcount");
        if (declared != null && declared.matches("\\d+")) {
            return Integer.parseInt(declared) - headerRowCount(root);
        }
        return visibleRows().size();
    }

    /** The rows rendered now, as header -> cell text. */
    public List<Map<String, String>> visibleRows() {
        WebElement root = grid.element();
        Map<String, String> columns = columnKeys(root);
        List<Map<String, String>> out = new ArrayList<>();
        for (WebElement row : root.findElements(ROWS)) {
            List<WebElement> cells = row.findElements(CELLS);
            if (cells.isEmpty()) {
                continue;   // header row
            }
            Map<String, String> map = new LinkedHashMap<>();
            for (int i = 0; i < cells.size(); i++) {
                String header = columns.getOrDefault(key(cells.get(i), i), "column " + (i + 1));
                map.put(header, cells.get(i).getText().trim());
            }
            out.add(map);
        }
        return out;
    }

    /** The row whose column has the value, scrolling through the whole grid; empty if there is none. */
    public Optional<Map<String, String>> findRow(String column, String value) {
        Optional<WebElement> row = locateRow(column, value);
        if (row.isEmpty()) {
            return Optional.empty();
        }
        return visibleRows().stream().filter(r -> value.equals(r.get(column))).findFirst();
    }

    public String cell(String matchColumn, String matchValue, String column) {
        return findRow(matchColumn, matchValue).map(r -> r.get(column)).orElseThrow(() ->
                new IllegalArgumentException("No row where '" + matchColumn + "' is '" + matchValue + "'"));
    }

    /** Clicks something inside the row, e.g. an edit button. */
    public void clickInRow(String column, String value, By inner) {
        Allure.step("Click " + inner + " in the row where '" + column + "' is '" + value + "'", () -> {
            JavascriptExecutor js = (JavascriptExecutor) DriverManager.getDriver();
            for (int attempt = 1; ; attempt++) {
                try {
                    WebElement target = locateRow(column, value).orElseThrow(() -> new IllegalArgumentException(
                            "No row where '" + column + "' is '" + value + "'")).findElement(inner);
                    // Scrolling makes a virtual grid render its rows again: find the row once more afterwards.
                    js.executeScript("arguments[0].scrollIntoView({block:'nearest'});", target);
                    sleep(60);
                    WebElement root = grid.element();
                    com.accelerator.core.Actionability.click(rowOnScreen(root, column, value).orElseThrow().findElement(inner),
                            "the row with " + column + " '" + value + "'");
                    return;
                } catch (org.openqa.selenium.StaleElementReferenceException e) {
                    if (attempt == 3) {
                        throw e;
                    }
                }
            }
        });
    }

    /** Clicks a column header, which sorts the grid in most libraries. */
    public void sortBy(String column) {
        Allure.step("Sort by '" + column + "'", () -> com.accelerator.core.Actionability.click(grid.element().findElements(HEADERS).stream()
                .filter(h -> h.getText().trim().equals(column)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No column '" + column + "' in " + headers())),
                "column header '" + column + "'"));
    }

    private Optional<WebElement> locateRow(String column, String value) {
        WebElement root = grid.element();
        JavascriptExecutor js = (JavascriptExecutor) DriverManager.getDriver();
        WebElement scroller = scroller(root);
        js.executeScript("arguments[0].scrollTop = 0;", scroller);
        for (int i = 0; i < 2000; i++) {
            Optional<WebElement> row = rowOnScreen(root, column, value);
            if (row.isPresent()) {
                return row;
            }
            Boolean moved = (Boolean) js.executeScript(
                    "const s = arguments[0], before = s.scrollTop; s.scrollTop = before + Math.max(40, s.clientHeight * 0.8);"
                            + "return s.scrollTop > before;", scroller);
            if (!Boolean.TRUE.equals(moved)) {
                return rowOnScreen(root, column, value);
            }
            sleep(40);   // let the grid render the rows that scrolled into view
        }
        return Optional.empty();
    }

    /** The matching row among those rendered now; rows replaced while reading are read again. */
    private Optional<WebElement> rowOnScreen(WebElement root, String column, String value) {
        for (int attempt = 1; ; attempt++) {
            try {
                return rowOnScreenOnce(root, column, value);
            } catch (org.openqa.selenium.StaleElementReferenceException e) {
                if (attempt == 3) {
                    throw e;
                }
                sleep(60);
            }
        }
    }

    /** One browser call per look: pairs cells with the header by aria-colindex, col-id or position. */
    private static final String FIND_ROW = """
            const [root, column, value] = arguments;
            const key = (el, i) => el.getAttribute('aria-colindex') ? 'i' + el.getAttribute('aria-colindex')
                : (el.getAttribute('col-id') ? 'c' + el.getAttribute('col-id') : 'p' + i);
            const headers = [...root.querySelectorAll('[role=columnheader]')];
            const h = headers.findIndex(x => x.innerText.trim() === column);
            if (h < 0) return { error: 'No column \\'' + column + '\\' in ' + JSON.stringify(headers.map(x => x.innerText.trim())) };
            const wanted = key(headers[h], h);
            for (const row of root.querySelectorAll('[role=row]')) {
              const cells = [...row.querySelectorAll('[role=gridcell], [role=cell]')];
              for (let i = 0; i < cells.length; i++) {
                if (key(cells[i], i) === wanted && cells[i].innerText.trim() === value) return { row: row };
              }
            }
            return {};
            """;

    @SuppressWarnings("unchecked")
    private Optional<WebElement> rowOnScreenOnce(WebElement root, String column, String value) {
        Map<String, Object> r = (Map<String, Object>) ((JavascriptExecutor) DriverManager.getDriver())
                .executeScript(FIND_ROW, root, column, value);
        if (r.get("error") != null) {
            throw new IllegalArgumentException(String.valueOf(r.get("error")));
        }
        return Optional.ofNullable((WebElement) r.get("row"));
    }

    /** Column key (aria-colindex, col-id or position) -> header text. */
    private static Map<String, String> columnKeys(WebElement root) {
        Map<String, String> out = new LinkedHashMap<>();
        List<WebElement> headers = root.findElements(HEADERS);
        for (int i = 0; i < headers.size(); i++) {
            out.put(key(headers.get(i), i), headers.get(i).getText().trim());
        }
        return out;
    }

    private static String key(WebElement cell, int position) {
        String colIndex = cell.getDomAttribute("aria-colindex");
        if (colIndex != null) {
            return "i" + colIndex;
        }
        String colId = cell.getDomAttribute("col-id");
        return colId != null ? "c" + colId : "p" + position;
    }

    private static WebElement scroller(WebElement root) {
        List<WebElement> inner = root.findElements(By.cssSelector(SCROLLER));
        return inner.isEmpty() ? root : inner.get(0);
    }

    private static int headerRowCount(WebElement root) {
        return (int) root.findElements(ROWS).stream().filter(r -> !r.findElements(HEADERS).isEmpty()).count();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
