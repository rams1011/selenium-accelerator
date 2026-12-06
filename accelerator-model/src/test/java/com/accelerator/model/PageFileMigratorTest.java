package com.accelerator.model;

import org.testng.Assert;
import org.testng.annotations.Test;

public class PageFileMigratorTest {

    @Test
    public void theVersionGoesAfterTheLeadingComments() {
        String v1 = "# yaml-language-server: $schema=x\n# Generated\nurl: /login\nelements:\n  A: id=a\n";
        Assert.assertEquals(PageFileMigrator.migrate(v1),
                "# yaml-language-server: $schema=x\n# Generated\nschemaVersion: 2\nurl: /login\nelements:\n  A: id=a\n");
    }

    @Test
    public void currentFilesAreLeftAloneAndOldVersionsAreReplaced() {
        String v2 = "schemaVersion: 2\nelements:\n  A: id=a\n";
        Assert.assertSame(PageFileMigrator.migrate(v2), v2);
        Assert.assertEquals(PageFileMigrator.migrate("schemaVersion: 1\nelements: {}\n"), "schemaVersion: 2\nelements: {}\n");
        Assert.assertEquals(PageFileMigrator.migrate("url: /\r\nelements: {}\r\n"), "schemaVersion: 2\r\nurl: /\r\nelements: {}\r\n");
    }

    @Test
    public void migratedFilesReadAsVersion2() {
        PageModel page = PageFileReader.read("X", PageFileMigrator.migrate("url: /x\nelements:\n  A: [id=a, text=A]\n"), "x.yaml");
        Assert.assertEquals(page.schemaVersion(), 2);
        Assert.assertEquals(page.locators("A").size(), 2);
    }
}
