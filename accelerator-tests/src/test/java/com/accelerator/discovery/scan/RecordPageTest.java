package com.accelerator.discovery.scan;

import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.Test;

import java.util.List;

/** The page of one record (site/record.html): nothing in its file belongs to that record only, or is found by position. */
@Test(singleThreaded = true)
public class RecordPageTest {

    @AfterClass(alwaysRun = true)
    public void closeBrowser() {
        ScanBrowser.close();
    }

    private static PageModel page() throws Exception {
        return ScanBrowser.page("/record.html?empNumber=7", "Record");
    }

    private static List<String> names() throws Exception {
        return List.copyOf(page().elementNames());
    }

    @Test
    public void linksDoNotKeepTheRecordsId() throws Exception {
        PageModel page = page();
        Assert.assertEquals(page.locators("Contact details link"), List.of("text=Contact details", "css=a[href^='/contact.html?empNumber=']"));
        Assert.assertTrue(page.locators("Print view link").contains("css=a[href^='/print.html?empNumber='][href$='&view=print']"),
                page.locators("Print view link").toString());
        Assert.assertTrue(page.locators("Team link").contains("css=a[href='/team/12']"), "another id is that link's own: " + page.locators("Team link"));
    }

    @Test
    public void aTabAroundALinkIsOneElement() throws Exception {
        List<String> names = names();
        Assert.assertTrue(names.contains("Contact details link") && !names.contains("Contact details tab"), names.toString());
        Assert.assertTrue(names.contains("History tab"), "a tab of its own stays: " + names);
    }

    @Test
    public void buttonsWithTheSameTextAreFoundByTheirSection() throws Exception {
        PageModel page = page();
        Assert.assertEquals(page.locators("Save button").get(0),
                "xpath=(//h6[normalize-space()='Personal data']/following::button[normalize-space()='Save'])[1]");
        Assert.assertEquals(page.locators("Save button 2").get(0),
                "xpath=(//h6[normalize-space()='Custom data']/following::button[normalize-space()='Save'])[1]");
        Assert.assertTrue(page.locators("Save button 3").stream().noneMatch(l -> l.contains("Asha")),
                "a person's name is no lasting heading: " + page.locators("Save button 3"));
    }

    @Test
    public void aCheckboxIsFoundByItsLabelBeforeItsType() throws Exception {
        Assert.assertEquals(page().locators("Edit checkbox").get(0), "xpath=//label[normalize-space()='Edit']//input");
    }

    @Test
    public void aTableWithOneRowHasRowElements() throws Exception {
        PageModel page = page();
        List<String> names = names();
        for (String name : List.of("Select row checkbox", "Edit row button", "Delete row button", "Open row link", "Added By row link")) {
            Assert.assertTrue(names.contains(name), name + " in " + names);
            Assert.assertTrue(page.locators(name).stream().allMatch(l -> l.contains("${fileName}")), name + ": " + page.locators(name));
        }
        Assert.assertTrue(names.contains("Select all checkbox"), names.toString());
        Assert.assertTrue(names.stream().noneMatch(n -> n.matches("(Checkbox|Button|Edit button|Delete button)( \\d+)?")), names.toString());
        Assert.assertTrue(names.stream().allMatch(n -> page.locators(n).stream().noneMatch(l -> l.contains("Omar") || l.contains("contract"))),
                "the row's own texts are in no locator");
    }
}
