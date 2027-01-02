package com.accelerator.element;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

public class FormFillerNamesTest {

    @Test
    public void namesIgnoreCaseSpacesAndPunctuation() {
        Assert.assertEquals(FormFiller.normalize("From city"), "fromcity");
        Assert.assertEquals(FormFiller.normalize("fromCity"), "fromcity");
        Assert.assertEquals(FormFiller.normalize("from_city"), "fromcity");
        Assert.assertEquals(FormFiller.normalize("Client / project"), "clientproject");
    }

    @Test
    public void kindWordsAreOptionalAndButtonsAreNeverFilled() {
        Map<String, String> index = FormFiller.index(List.of(
                "Hotel needed checkbox", "Project dropdown", "Save button", "Business radio", "Hotel name"));
        Assert.assertEquals(index.get("hotelneeded"), "Hotel needed checkbox");
        Assert.assertEquals(index.get("hotelneededcheckbox"), "Hotel needed checkbox");
        Assert.assertEquals(index.get("project"), "Project dropdown");
        Assert.assertEquals(index.get("business"), "Business radio");
        Assert.assertNull(index.get("save"), "buttons are not fillable");
        Assert.assertNull(index.get("savebutton"));
    }

    @Test
    public void fullNamesWinOverShortenedOnes() {
        Map<String, String> index = FormFiller.index(List.of("Notes field", "Notes"));
        Assert.assertEquals(index.get("notes"), "Notes");
    }
}
