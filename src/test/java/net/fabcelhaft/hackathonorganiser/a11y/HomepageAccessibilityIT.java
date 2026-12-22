package net.fabcelhaft.hackathonorganiser.a11y;

import static org.assertj.core.api.Assertions.assertThat;

import com.deque.html.axecore.playwright.AxeBuilder;
import com.deque.html.axecore.results.AxeResults;
import com.deque.html.axecore.results.Rule;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabcelhaft.hackathonorganiser.content.ContentPage;
import net.fabcelhaft.hackathonorganiser.content.ContentPageContext;
import net.fabcelhaft.hackathonorganiser.content.ContentPageRepository;
import net.fabcelhaft.hackathonorganiser.organisersettings.OrganiserSettings;
import net.fabcelhaft.hackathonorganiser.organisersettings.OrganiserSettingsRepository;
import net.fabcelhaft.hackathonorganiser.participant.Participant;
import net.fabcelhaft.hackathonorganiser.participant.ParticipantRepository;
import net.fabcelhaft.hackathonorganiser.participant.ParticipantStatus;
import net.fabcelhaft.hackathonorganiser.security.HackathonOidcUser;
import net.fabcelhaft.hackathonorganiser.topic.Topic;
import net.fabcelhaft.hackathonorganiser.topic.TopicApprovalStatus;
import net.fabcelhaft.hackathonorganiser.topic.TopicRepository;
import net.fabcelhaft.hackathonorganiser.user.User;
import net.fabcelhaft.hackathonorganiser.user.UserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.server.context.ServerSecurityContextRepository;
import org.springframework.security.web.server.context.WebSessionServerSecurityContextRepository;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import reactor.core.publisher.Mono;

/**
 * Automated WCAG 2.1 AA scan for SC-009 (T062; research.md §9). {@code WebTestClient} never builds
 * a real accessibility tree, so this is a genuinely new test category: a real running server
 * ({@code @SpringBootTest(RANDOM_PORT)}, the same pattern {@link
 * net.fabcelhaft.hackathonorganiser.ActuatorHealthIT} already established) driven by headless
 * Chromium via Playwright, scanned with Deque's first-party {@code AxeBuilder} for Playwright.
 * Zero {@code critical}/{@code serious} violations are asserted on each in-scope screen: the
 * homepage, the topic propose/edit forms, the Organiser settings screen, Content Page and Content
 * Image management, and the Info section. Per FR-030's explicit scope note, 002's pre-existing
 * organiser screens (Users, Skills, Custom Fields, Groups) are intentionally excluded.
 *
 * <p>Authentication is a pre-authenticated session, not a UI login flow (no live IdP needed):
 * {@link TestLoginSupport} registers a test-only {@code WebFilter}, ordered ahead of {@code
 * SecurityConfig}'s chain, that seeds a real {@link SecurityContext} into the {@code WebSession}
 * for a given persisted {@link User} — the same {@link HackathonOidcUser} principal shape
 * production login produces, just skipping the OAuth2 handshake. Playwright's {@link
 * BrowserContext} then carries that session cookie across every subsequent navigation, exactly as
 * a real browser would after a real login.
 *
 * <p>Chromium itself is resolved from the system package the devcontainer installs (via {@code
 * PLAYWRIGHT_CHROMIUM_EXECUTABLE} or the usual {@code /usr/bin/chromium} path) rather than
 * Playwright's own bundled download: this project's Linux distribution isn't one of Playwright's
 * officially supported targets, so its bundled browser build is missing several native libraries
 * here, while the distribution's own {@code chromium}/{@code chromium-sandbox} packages already
 * carry compatible ones. Playwright transparently falls back to its own bundled download when no
 * system Chromium is found (e.g. on an officially-supported CI runner).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(HomepageAccessibilityIT.TestLoginSupport.class)
class HomepageAccessibilityIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.6-alpine");

    @LocalServerPort
    int port;

    @Autowired
    UserRepository userRepository;

    @Autowired
    ParticipantRepository participantRepository;

    @Autowired
    TopicRepository topicRepository;

    @Autowired
    ContentPageRepository contentPageRepository;

    @Autowired
    OrganiserSettingsRepository organiserSettingsRepository;

    @Autowired
    DatabaseClient databaseClient;

    static Playwright playwright;
    static Browser browser;
    BrowserContext context;

    @BeforeAll
    static void launchBrowser() {
        playwright = Playwright.create();
        BrowserType.LaunchOptions options = new BrowserType.LaunchOptions()
                .setHeadless(true)
                .setArgs(List.of("--no-sandbox", "--disable-dev-shm-usage", "--disable-gpu"));
        Path systemChromium = resolveSystemChromium();
        if (systemChromium != null) {
            options.setExecutablePath(systemChromium);
        }
        browser = playwright.chromium().launch(options);
    }

    @AfterAll
    static void closeBrowser() {
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    @BeforeEach
    void newContext() {
        context = browser.newContext();
    }

    @AfterEach
    void closeContext() {
        if (context != null) {
            context.close();
        }
    }

    // --- Homepage (User Story 1, 3, 5) -----------------------------------------------------------

    @Test
    void unregisteredHomepageHasNoCriticalOrSeriousViolations() {
        User user = persistUser(false);
        loginAs(user);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/");
        assertNoSeriousViolations(page, "/ (unregistered)");
    }

    // --- Feature 013: the compact vote control and its announcement machinery -------------------

    // FR-008a/FR-008b: a count that changes without a page load is invisible to a screen reader
    // unless something announces it. The toggle state covers "did my vote register"; the polite
    // live region covers "what is the count now". One region per screen, not one per row — several
    // live regions at once are announced unreliably.
    @Test
    void theHomepageCarriesOneLiveRegionAndTogglableVoteControls() {
        User user = persistUser(false);
        persistTopic(user.getId(), "Own Approved Topic", TopicApprovalStatus.APPROVED);
        loginAs(user);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/");

        assertThat(page.locator("#vote-live-region").count())
                .withFailMessage("exactly one polite live region per screen (FR-008b)")
                .isEqualTo(1);
        assertThat(page.locator("#vote-live-region").getAttribute("aria-live")).isEqualTo("polite");
        assertThat(page.locator("[data-vote-button]").first().getAttribute("aria-pressed"))
                .withFailMessage("the vote control must expose its state as a toggle (FR-008a)")
                .isEqualTo("false");

        RowLayoutAssertions.assertNoStackedRowControls(page, "/ (vote control)");
        assertNoSeriousViolations(page, "/ (compact vote control)");
    }

    // FR-006a, SC-009: the point of the whole asynchronous branch. Voting on a row must not reload
    // the page and must not move the participant — before feature 013 every vote returned them to
    // the top of the page.
    @Test
    void votingUpdatesInPlaceWithoutReloadingThePageOrMovingFocus() {
        User user = persistUser(false);
        Topic topic = persistTopic(user.getId(), "Async Vote Topic", TopicApprovalStatus.APPROVED);
        loginAs(user);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/");

        // A marker on the live document: if the page reloads, it is gone.
        page.evaluate("() => { window.__notReloaded = true; }");

        var button = page.locator("[data-vote-button]").first();
        button.focus();
        button.click();

        // The live region is written ONLY after the server confirms (FR-008d), so waiting on it
        // proves the round trip completed. Waiting on aria-pressed would prove nothing — the
        // optimistic update sets that before any request is sent.
        page.waitForFunction("() => document.getElementById('vote-live-region').textContent.trim() !== ''");

        assertThat(page.evaluate("() => window.__notReloaded === true"))
                .withFailMessage("FR-006a: voting must not reload the page")
                .isEqualTo(Boolean.TRUE);
        assertThat(button.getAttribute("aria-label")).isEqualTo("Withdraw upvote for " + topic.getName() + ", 1 upvote");
        assertThat(page.evaluate("() => document.activeElement.hasAttribute('data-vote-button')"))
                .withFailMessage("FR-006a: the focused control must survive the update")
                .isEqualTo(Boolean.TRUE);
        assertThat(page.locator("#vote-live-region").textContent())
                .withFailMessage("FR-008b: the confirmed count must be announced")
                .contains("1 upvotes");

        // Toggling back must reverse it, in place, just the same.
        page.evaluate("() => { document.getElementById('vote-live-region').textContent = ''; }");
        button.click();
        page.waitForFunction("() => document.getElementById('vote-live-region').textContent.trim() !== ''");
        assertThat(button.getAttribute("aria-pressed")).isEqualTo("false");
        assertThat(page.locator("[data-vote-count]").first().textContent().trim()).isEqualTo("0");
    }

    // FR-006c, FR-006c1, FR-006c2, SC-009a: when the vote cannot be saved the optimistic count must
    // not stand, the explanation must be beside the control, and the row must not change size —
    // the notice overlays rather than reflows.
    @Test
    void aFailedVoteRevertsAndExplainsItselfBesideTheControlWithoutResizingTheRow() {
        User user = persistUser(false);
        persistTopic(user.getId(), "Failing Vote Topic", TopicApprovalStatus.APPROVED);
        loginAs(user);

        Page page = context.newPage();
        page.route("**/upvote", route -> route.abort());
        page.navigate(baseUrl() + "/");

        var row = page.locator("tbody tr").first();
        double heightBefore = row.boundingBox().height;
        var button = page.locator("[data-vote-button]").first();

        button.click();
        page.waitForSelector(".vote-notice");

        assertThat(button.getAttribute("aria-pressed"))
                .withFailMessage("FR-006c: a failed vote must revert the optimistic state")
                .isEqualTo("false");
        assertThat(page.locator("[data-vote-count]").first().textContent().trim()).isEqualTo("0");
        assertThat(page.locator(".vote-notice").getAttribute("role"))
                .withFailMessage("FR-008e: the failure must reach assistive technology too")
                .isEqualTo("alert");
        assertThat(row.boundingBox().height)
                .withFailMessage("FR-006c2: the notice must overlay, never reflow the row")
                .isEqualTo(heightBefore);
        assertThat(page.locator("#vote-live-region").textContent())
                .withFailMessage("FR-008d: a failed vote must never be announced as a success")
                .doesNotContain("Upvoted");
    }

    // FR-006b, SC-010: the enhancement is a convenience; without it the form must still work.
    @Test
    void votingStillWorksWithJavaScriptDisabled() {
        User user = persistUser(false);
        persistTopic(user.getId(), "No Script Topic", TopicApprovalStatus.APPROVED);
        loginAs(user);

        BrowserContext noScript =
                browser.newContext(new Browser.NewContextOptions().setJavaScriptEnabled(false));
        Page loginPage = noScript.newPage();
        loginPage.navigate(baseUrl() + "/__test-login?userId=" + user.getId());
        loginPage.close();
        Page page = noScript.newPage();
        page.navigate(baseUrl() + "/");

        page.locator("[data-vote-button]").first().click();
        page.waitForLoadState();

        assertThat(page.locator("[data-vote-button]").first().getAttribute("aria-pressed"))
                .withFailMessage("FR-006b: the plain form submission must still record the vote")
                .isEqualTo("true");
        noScript.close();
    }

    @Test
    void registeredHomepageWithTopicsAndRevokeDialogHasNoCriticalOrSeriousViolations() {
        User user = persistUser(false);
        persistParticipant(user.getId(), ParticipantStatus.ACTIVE);
        persistTopic(user.getId(), "Own Approved Topic", TopicApprovalStatus.APPROVED);
        persistTopic(user.getId(), "Own Pending Topic", TopicApprovalStatus.PENDING);
        loginAs(user);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/");
        assertNoSeriousViolations(page, "/ (registered, with topics)");
    }

    @Test
    void homepageTopicTableWithAJoinActionHasNoCriticalOrSeriousViolations() {
        // Feature 005 (US2, US3): the Home Page's 3-column topic table, including a rendered
        // "Join" action for an eligible viewer with an open Topic to join.
        User author = persistUser(false);
        persistParticipant(author.getId(), ParticipantStatus.ACTIVE);
        persistTopic(author.getId(), "Joinable Topic", TopicApprovalStatus.APPROVED);
        User viewer = persistUser(false);
        persistParticipant(viewer.getId(), ParticipantStatus.ACTIVE);
        loginAs(viewer);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/");
        assertNoSeriousViolations(page, "/ (topic table with Join action)");
    }

    @Test
    void homepageWithPinnedOwnTopicsAndViewDetailsLinksHasNoCriticalOrSeriousViolations() {
        // Feature 005 (US9, US10): the viewer's own Pending and Approved Topics pinned above the
        // fullness-sorted rows, each with a rendered "View Details" link.
        User user = persistUser(false);
        persistParticipant(user.getId(), ParticipantStatus.ACTIVE);
        persistTopic(user.getId(), "Pinned Pending Topic", TopicApprovalStatus.PENDING);
        persistTopic(user.getId(), "Pinned Approved Topic", TopicApprovalStatus.APPROVED);
        loginAs(user);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/");
        assertNoSeriousViolations(page, "/ (pinned own Topics + View Details)");
    }

    @Test
    void homepageWithUpvoteControlsAndAReferenceNumberHasNoCriticalOrSeriousViolations() {
        // Feature 012 (US1, US2): both the toggling Upvote/Withdraw-upvote control (in each of its
        // two states) and a Topic's reference number badge appear in the same row.
        User author = persistUser(false);
        Topic topic = persistTopic(author.getId(), "Upvoted Topic", TopicApprovalStatus.APPROVED);
        topic.setReferenceNumber(1);
        topicRepository.save(topic).block();
        User voter = persistUser(false);
        castUpvote(topic.getId(), voter.getId());
        loginAs(voter);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/");
        assertNoSeriousViolations(page, "/ (upvote control + reference number)");
    }

    // --- Topic propose/edit forms (User Story 3) --------------------------------------------------

    @Test
    void topicProposeFormHasNoCriticalOrSeriousViolations() {
        User user = persistUser(false);
        persistParticipant(user.getId(), ParticipantStatus.ACTIVE);
        loginAs(user);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/topics/new");
        assertNoSeriousViolations(page, "/topics/new");
    }

    @Test
    void topicEditFormHasNoCriticalOrSeriousViolations() {
        User user = persistUser(false);
        persistParticipant(user.getId(), ParticipantStatus.ACTIVE);
        Topic topic = persistTopic(user.getId(), "Editable Topic", TopicApprovalStatus.APPROVED);
        loginAs(user);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/topics/" + topic.getId() + "/edit");
        assertNoSeriousViolations(page, "/topics/{id}/edit");
    }

    // --- Organiser settings (User Story 2, 4) -----------------------------------------------------

    @Test
    void organiserSettingsHasNoCriticalOrSeriousViolations() {
        User organiser = persistUser(true);
        loginAs(organiser);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/organiser/settings");
        assertNoSeriousViolations(page, "/organiser/settings");
    }

    // --- Content Page management (User Story 6) ---------------------------------------------------

    @Test
    void contentPageManagementHasNoCriticalOrSeriousViolations() {
        User organiser = persistUser(true);
        ContentPage existing = persistContentPage();
        loginAs(organiser);

        Page listPage = context.newPage();
        listPage.navigate(baseUrl() + "/organiser/content-pages");
        assertNoSeriousViolations(listPage, "/organiser/content-pages");

        Page newFormPage = context.newPage();
        newFormPage.navigate(baseUrl() + "/organiser/content-pages/new");
        assertNoSeriousViolations(newFormPage, "/organiser/content-pages/new");

        Page editFormPage = context.newPage();
        editFormPage.navigate(baseUrl() + "/organiser/content-pages/" + existing.getId() + "/edit");
        assertNoSeriousViolations(editFormPage, "/organiser/content-pages/{id}/edit");
    }

    // --- Content Image management (User Story 7) --------------------------------------------------

    @Test
    void contentImageManagementHasNoCriticalOrSeriousViolations() {
        User organiser = persistUser(true);
        loginAs(organiser);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/organiser/content-images");
        assertNoSeriousViolations(page, "/organiser/content-images");
    }

    // --- Info section (User Story 5) ---------------------------------------------------------------

    @Test
    void infoSectionHasNoCriticalOrSeriousViolations() {
        User user = persistUser(false);
        ContentPage infoPage = persistContentPage();
        loginAs(user);

        Page listPage = context.newPage();
        listPage.navigate(baseUrl() + "/info");
        assertNoSeriousViolations(listPage, "/info");

        Page detailPage = context.newPage();
        detailPage.navigate(baseUrl() + "/info/" + infoPage.getId());
        assertNoSeriousViolations(detailPage, "/info/{id}");
    }

    // --- Test support --------------------------------------------------------------------------

    private void assertNoSeriousViolations(Page page, String label) {
        AxeResults results = new AxeBuilder(page).analyze();
        List<Rule> seriousOrCritical = results.getViolations().stream()
                .filter(rule -> "serious".equals(rule.getImpact()) || "critical".equals(rule.getImpact()))
                .toList();
        assertThat(seriousOrCritical)
                .withFailMessage(() -> label + " has critical/serious WCAG 2.1 AA violations: "
                        + seriousOrCritical.stream()
                                .map(rule -> rule.getId() + " (" + rule.getImpact() + "): " + rule.getHelp()
                                        + " " + rule.getNodes().stream().map(n -> n.getHtml()).toList())
                                .collect(Collectors.joining("; ")))
                .isEmpty();
    }

    private void loginAs(User user) {
        Page loginPage = context.newPage();
        loginPage.navigate(baseUrl() + "/__test-login?userId=" + user.getId());
        loginPage.close();
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private static Path resolveSystemChromium() {
        List<String> candidates = new ArrayList<>();
        String override = System.getenv("PLAYWRIGHT_CHROMIUM_EXECUTABLE");
        if (override != null && !override.isBlank()) {
            candidates.add(override);
        }
        candidates.add("/usr/bin/chromium");
        candidates.add("/usr/bin/chromium-browser");
        candidates.add("/usr/bin/google-chrome");
        return candidates.stream().map(Path::of).filter(Files::isExecutable).findFirst().orElse(null);
    }

    private User persistUser(boolean organiser) {
        User user = new User();
        user.setOidcSubject("sub-" + UUID.randomUUID());
        user.setDisplayName("User " + UUID.randomUUID());
        user.setEmail("user-" + UUID.randomUUID() + "@example.com");
        user.setOrganiser(organiser);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        return userRepository.save(user).block();
    }

    private Participant persistParticipant(UUID userId, ParticipantStatus status) {
        Participant participant = new Participant();
        participant.setUserId(userId);
        participant.setStatus(status);
        Instant now = Instant.now();
        participant.setCreatedAt(now);
        participant.setUpdatedAt(now);
        return participantRepository.save(participant).block();
    }

    private Topic persistTopic(UUID creatorUserId, String name, TopicApprovalStatus approvalStatus) {
        Topic topic = new Topic();
        topic.setName(name + " " + UUID.randomUUID());
        topic.setDescription("Description");
        topic.setCreatedByUserId(creatorUserId);
        topic.setApprovalStatus(approvalStatus);
        Instant now = Instant.now();
        topic.setCreatedAt(now);
        topic.setUpdatedAt(now);
        return topicRepository.save(topic).block();
    }

    private void castUpvote(UUID topicId, UUID userId) {
        databaseClient
                .sql("INSERT INTO topic_upvotes (topic_id, user_id) VALUES (:tid, :uid)")
                .bind("tid", topicId)
                .bind("uid", userId)
                .then()
                .block();
    }

    private ContentPage persistContentPage() {
        ContentPage page = new ContentPage();
        page.setTitle("Scanned Page " + UUID.randomUUID());
        page.setBodyMarkdown("# Heading\n\nSome *content*.");
        page.setSortIndex(0);
        page.setContext(ContentPageContext.NONE);
        Instant now = Instant.now();
        page.setCreatedAt(now);
        page.setUpdatedAt(now);
        return contentPageRepository.save(page).block();
    }

    /**
     * Test-only pre-authentication backdoor (research.md §9): seeds a real {@link
     * SecurityContext} into the {@code WebSession} for {@code GET /__test-login?userId=...},
     * skipping the OAuth2 handshake entirely — no live IdP is started for this suite. Registered
     * only in this test's {@code ApplicationContext}, never in production.
     */
    @TestConfiguration
    static class TestLoginSupport {

        @Bean
        @Order(Ordered.HIGHEST_PRECEDENCE)
        org.springframework.web.server.WebFilter testLoginFilter(UserRepository userRepository) {
            ServerSecurityContextRepository securityContextRepository =
                    new WebSessionServerSecurityContextRepository();
            return (exchange, chain) -> {
                if (!"/__test-login".equals(exchange.getRequest().getPath().value())) {
                    return chain.filter(exchange);
                }
                String userIdParam = exchange.getRequest().getQueryParams().getFirst("userId");
                return Mono.fromCallable(() -> UUID.fromString(userIdParam))
                        .flatMap(userRepository::findById)
                        .flatMap(user -> {
                            SecurityContext securityContext = new SecurityContextImpl(authenticationFor(user));
                            return securityContextRepository
                                    .save(exchange, securityContext)
                                    .then(Mono.defer(() -> {
                                        exchange.getResponse().setStatusCode(HttpStatus.OK);
                                        return exchange.getResponse().setComplete();
                                    }));
                        });
            };
        }

        private static Authentication authenticationFor(User user) {
            OidcIdToken idToken = OidcIdToken.withTokenValue("test-token")
                    .subject(user.getOidcSubject())
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600))
                    .claim("name", user.getDisplayName())
                    .build();
            Set<GrantedAuthority> authorities = user.isOrganiser()
                    ? Set.of(new SimpleGrantedAuthority("ROLE_USER"), new SimpleGrantedAuthority("ROLE_ORGANISER"))
                    : Set.of(new SimpleGrantedAuthority("ROLE_USER"));
            DefaultOidcUser delegate = new DefaultOidcUser(authorities, idToken);
            HackathonOidcUser principal = new HackathonOidcUser(user, delegate);
            return new UsernamePasswordAuthenticationToken(principal, null, authorities);
        }
    }
}
