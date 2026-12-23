package com.accelerator.bdd.steps;

import com.accelerator.api.ApiClient;
import com.accelerator.api.ApiResponse;
import com.accelerator.data.Cleanup;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;

/**
 * Test data through the application's API: create what a scenario needs before it starts, and remove it after.
 * <pre>
 *   Given I call the API "POST" "/api/customers" with:
 *     """
 *     { "name": "UI customer ${run.id}" }
 *     """
 *   And the API response status should be 201
 *   And I store "id" from the API response as "customerId"
 *   And I delete "/api/customers/${customerId}" through the API after the scenario
 * </pre>
 * The client uses {@code api.base.url} (default {@code base.url}) and the {@code api.token} secret if there is one.
 */
public class ApiSteps extends StepSupport {

    private ApiClient client;
    private ApiResponse last;

    @Given("I call the API {string} {string}")
    public void call(String method, String path) {
        last = client().send(v(method).toUpperCase(), v(path), null);
    }

    @Given("I call the API {string} {string} with:")
    public void callWith(String method, String path, String body) {
        last = client().send(v(method).toUpperCase(), v(path), v(body));
    }

    @Then("the API response status should be {int}")
    public void status(int expected) {
        response().expectStatus(expected);
    }

    /** {@code "id"}, {@code "customer.address.city"}, {@code "items.0.sku"} or a JSON pointer. */
    @When("I store {string} from the API response as {string}")
    public void store(String path, String variable) {
        ctx().put(v(variable), response().field(v(path)));
    }

    @Given("I delete {string} through the API after the scenario")
    public void deleteAfter(String path) {
        String resolved = v(path);
        ApiClient api = client();
        Cleanup.register("DELETE " + resolved, () -> api.delete(resolved).expectStatus(200, 202, 204, 404));
    }

    private ApiClient client() {
        if (client == null) {
            client = ApiClient.create();
        }
        return client;
    }

    private ApiResponse response() {
        if (last == null) {
            throw new IllegalStateException("No API call yet: start with 'I call the API \"GET\" \"/path\"'");
        }
        return last;
    }
}
