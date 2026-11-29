package com.accelerator.data;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Feeds a test method from a data file, one invocation per row:
 * <pre>
 * &#64;Test(dataProvider = "testData", dataProviderClass = DataProviders.class)
 * &#64;TestData("testdata/invalid-logins.csv")
 * public void invalidLogin(String username, String password, String expectedError) { ... }
 * </pre>
 * Columns are passed to the parameters in order (or by name, if the code is compiled with -parameters).
 * A single {@code Map} parameter gets the whole row; a single record or POJO parameter is filled from the
 * columns by name. Values are converted to the parameter types: numbers, booleans, enums (any case), dates.
 *
 * @see DataSource for the supported formats (CSV, Excel, JSON, YAML)
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface TestData {

    /** The file, e.g. "testdata/logins.csv" or "testdata/logins.xlsx#Invalid" for one Excel sheet. */
    String value();

    /** Keep only matching rows: "run=yes" or "env=qa, priority=high" (case-insensitive). */
    String where() default "";
}
