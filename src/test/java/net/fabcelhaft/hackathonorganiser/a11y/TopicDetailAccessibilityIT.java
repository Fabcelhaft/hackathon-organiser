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
import net.fabcelhaft.hackathonorganiser.audit.AuditActor;
import net.fabcelhaft.hackathonorganiser.group.GroupService;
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
 * Automated WCAG 2.1 AA scan for the Topic Details view (T076; SC-008; research.md §9), reusing
 * 003's Playwright + axe-core suite exactly the way {@code HomepageAccessibilityIT} and {@code
 * TopicOverviewAccessibilityIT} already established.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(TopicDetailAccessibilityIT.TestLoginSupport.class)
class TopicDetailAccessibilityIT {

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
    GroupService groupService;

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

    @Test
    void topicDetailsWithNoGroupYetHasNoCriticalOrSeriousViolations() {
        User author = persistUser(false);
        persistParticipant(author.getId(), ParticipantStatus.ACTIVE);
        Topic topic = persistTopic(author.getId(), "No Group Detail Topic");
        loginAs(author);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/topics/" + topic.getId());
        assertNoSeriousViolations(page, "/topics/{id} (no Group yet)");
    }

    @Test
    void topicDetailsWithAJoinedMemberAndAComplianceBadgeHasNoCriticalOrSeriousViolations() {
        User author = persistUser(false);
        Participant participant = persistParticipant(author.getId(), ParticipantStatus.ACTIVE);
        Topic topic = persistTopic(author.getId(), "Joined Detail Topic");
        groupService
                .create(topic.getId(), List.of(participant.getId()), new AuditActor(author.getId(), false))
                .block();
        loginAs(author);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/topics/" + topic.getId());
        assertNoSeriousViolations(page, "/topics/{id} (with joined member + Compliance badge)");
    }

    /**
     * Feature 010 (T040): the rendered-markdown description section and the Attachments section are
     * new markup on this page, and the markdown body can introduce headings of its own. Asserts
     * both that axe stays clean and that the Topic name remains the single {@code <h1>} — author
     * headings are shifted to {@code <h2>}+ by {@code MarkdownRenderer} (FR-005), so a description
     * can never open a second top-level heading.
     */
    @Test
    void topicDetailsWithARenderedMarkdownDescriptionAndAttachmentsHasNoCriticalOrSeriousViolations() {
        User author = persistUser(false);
        persistParticipant(author.getId(), ParticipantStatus.ACTIVE);
        Topic topic = persistTopic(author.getId(), "Markdown Detail Topic");
        topic.setDescription("# Author Heading\n\n- one\n- two\n\nSee https://example.org/docs.");
        topicRepository.save(topic).block();
        loginAs(author);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/topics/" + topic.getId());

        assertNoSeriousViolations(page, "/topics/{id} (rendered markdown + attachments section)");
        assertThat(page.locator("h1").count()).isEqualTo(1);
        assertThat(page.locator("section.topic-description h2").count()).isEqualTo(1);
        assertThat(page.locator("#attachments, h2:text('Attachments')").count())
                .isGreaterThan(0);
    }

    /**
     * Feature 010 (T041): the Topic form gained a markdown hint associated via
     * {@code aria-describedby} and, on the edit path, a labelled file input — both new controls
     * that axe checks for label and description association.
     */
    @Test
    void theTopicEditFormWithItsMarkdownHintAndUploadControlHasNoCriticalOrSeriousViolations() {
        User author = persistUser(false);
        persistParticipant(author.getId(), ParticipantStatus.ACTIVE);
        Topic topic = persistTopic(author.getId(), "Form A11y Topic");
        loginAs(author);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/topics/" + topic.getId() + "/edit");

        assertNoSeriousViolations(page, "/topics/{id}/edit (markdown hint + upload control)");
        assertThat(page.locator("#description[aria-describedby='description-hint']").count())
                .isEqualTo(1);
        assertThat(page.locator("#description-hint").count()).isEqualTo(1);
        assertThat(page.locator("input[type='file']#file").count()).isEqualTo(1);
        assertThat(page.locator("label[for='file']").count()).isEqualTo(1);
    }

    @Test
    void topicDetailsWithTheAuthorRowUpvoteControlAndAReferenceNumberHasNoCriticalOrSeriousViolations() {
        // Feature 012 (US1, US2, US3): the new leading Author row, the toggling Upvote/Withdraw-
        // upvote control, and the Reference # row, all on the same page.
        User author = persistUser(false);
        Topic topic = persistTopic(author.getId(), "Detail Upvoted Topic");
        topic.setReferenceNumber(1);
        topicRepository.save(topic).block();
        User voter = persistUser(false);
        castUpvote(topic.getId(), voter.getId());
        loginAs(voter);

        Page page = context.newPage();
        page.navigate(baseUrl() + "/topics/" + topic.getId());

        assertNoSeriousViolations(page, "/topics/{id} (author row + upvote control + reference number)");
        assertThat(page.locator("th:text('Author')").count()).isEqualTo(1);
        assertThat(page.locator("th:text('Reference #')").count()).isEqualTo(1);
    }

    // --- Test support --------------------------------------------------------------------------

    private void castUpvote(UUID topicId, UUID userId) {
        databaseClient
                .sql("INSERT INTO topic_upvotes (topic_id, user_id) VALUES (:tid, :uid)")
                .bind("tid", topicId)
                .bind("uid", userId)
                .then()
                .block();
    }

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

    private Topic persistTopic(UUID creatorUserId, String name) {
        Topic topic = new Topic();
        topic.setName(name + " " + UUID.randomUUID());
        topic.setDescription("Description");
        topic.setCreatedByUserId(creatorUserId);
        topic.setApprovalStatus(TopicApprovalStatus.APPROVED);
        Instant now = Instant.now();
        topic.setCreatedAt(now);
        topic.setUpdatedAt(now);
        return topicRepository.save(topic).block();
    }

    /**
     * Test-only pre-authentication backdoor (research.md §9) — see {@code
     * HomepageAccessibilityIT.TestLoginSupport} for the full rationale; duplicated here rather than
     * shared since each {@code a11y.*IT} class is an independent {@code @SpringBootTest} context.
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
