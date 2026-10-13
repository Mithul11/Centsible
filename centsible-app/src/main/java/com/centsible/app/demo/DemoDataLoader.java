package com.centsible.app.demo;

import com.centsible.app.auth.AuthService;
import com.centsible.app.auth.UserAccount;
import com.centsible.app.auth.UserAccountRepository;
import com.centsible.core.categorization.CategoryRuleService;
import com.centsible.core.categorization.CategoryRuleService.CreateRule;
import com.centsible.core.common.ConflictException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerCommands.CreateAccount;
import com.centsible.core.ledger.LedgerCommands.Origin;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.seed.DemoDataGenerator;
import com.centsible.core.seed.DemoDataGenerator.DemoDataset;
import com.centsible.core.seed.DemoDataGenerator.DemoTransaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Loads the synthetic demo user and six months of generated data at startup, through the same services as the
 * API (signup, account creation, {@link TransactionService#record}) so every ledger rule applies.
 *
 * <p>Safe to run on every start: the user is looked up by email, and every account and transaction is written
 * with a fixed idempotency key, so a restart replays instead of duplicating.
 *
 * <p>Runs only when the {@code demo} profile is active <em>and</em> {@code centsible.demo.enabled=true} (set only
 * in {@code application-demo.yml}); it refuses to run alongside a {@code prod} profile, without a
 * {@code CENTSIBLE_DEMO_PASSWORD}, or for an email outside the reserved {@code .test} domain.
 */
@Component
@Profile("demo")
@ConditionalOnProperty(name = "centsible.demo.enabled", havingValue = "true")
@EnableConfigurationProperties(DemoProperties.class)
public class DemoDataLoader implements ApplicationRunner {

    static final int MIN_PASSWORD_LENGTH = 12;
    private static final Set<String> FORBIDDEN_PROFILES = Set.of("prod", "production");
    private static final Logger log = LoggerFactory.getLogger(DemoDataLoader.class);

    /** A few starter rules so imports in the demo are categorised out of the box. */
    private static final List<CreateRule> STARTER_RULES = List.of(
            new CreateRule(null, "SWIGGY", "Food", null),
            new CreateRule(null, "ZOMATO", "Food", null),
            new CreateRule(null, "NORTHWIND DEMO FINANCE", "Loan EMI", null),
            new CreateRule(null, "NETFLIX", "Subscriptions", null));

    private final DemoProperties properties;
    private final Environment environment;
    private final UserAccountRepository users;
    private final AuthService authService;
    private final AccountService accounts;
    private final TransactionService transactions;
    private final CategoryRuleService rules;

    public DemoDataLoader(DemoProperties properties, Environment environment, UserAccountRepository users,
                          AuthService authService, AccountService accounts, TransactionService transactions,
                          CategoryRuleService rules) {
        this.properties = properties;
        this.environment = environment;
        this.users = users;
        this.authService = authService;
        this.accounts = accounts;
        this.transactions = transactions;
        this.rules = rules;
    }

    @Override
    public void run(ApplicationArguments args) {
        requireSafeToRun();
        DemoDataset dataset = DemoDataGenerator.generate(
                properties.seed() == null ? DemoDataGenerator.DEFAULT_SEED : properties.seed(),
                properties.endMonth() == null || properties.endMonth().isBlank() ? DemoDataGenerator.DEFAULT_END_MONTH
                        : YearMonth.parse(properties.endMonth().strip()));
        UUID userId = users.findByEmail(properties.email().toLowerCase(Locale.ROOT))
                .map(UserAccount::getId)
                .orElseGet(() -> authService.signup(properties.email(), properties.password()).getId());

        AccountView account = accounts.createAccount(userId, IdempotencyKey.of("demo-account-" + dataset.accountKey()),
                new CreateAccount(dataset.accountName(), AccountType.BANK, Money.INR, dataset.openingBalance(),
                        dataset.openingDate())).value();
        for (CreateRule rule : STARTER_RULES) {
            try {
                rules.create(userId, rule);
            } catch (ConflictException alreadyThere) {
                // Loaded on an earlier start.
            }
        }
        int created = 0;
        for (DemoTransaction row : dataset.transactions()) {
            IdempotentResult<TransactionView> result = transactions.record(userId,
                    IdempotencyKey.of("demo-txn-" + row.reference()),
                    new RecordTransaction(row.direction().toKind(), account.id(), null, row.amount(), row.date(),
                            row.description(), row.category(), List.of(), List.of()),
                    new Origin(TransactionSource.SEED, row.reference()));
            if (!result.replayed()) {
                created++;
            }
        }
        log.info("Demo data ready: {} synthetic transactions ({} new).", dataset.transactions().size(), created);
    }

    private void requireSafeToRun() {
        boolean forbidden = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(profile -> FORBIDDEN_PROFILES.contains(profile.toLowerCase(Locale.ROOT)));
        if (forbidden || !environment.matchesProfiles("demo") || !properties.enabled()) {
            throw new IllegalStateException("Demo data can only be loaded with the demo profile and never in prod.");
        }
        String email = properties.email();
        if (email == null || !email.toLowerCase(Locale.ROOT).endsWith(".test")) {
            throw new IllegalStateException("centsible.demo.email must use the reserved .test domain.");
        }
        String password = properties.password();
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException("Set CENTSIBLE_DEMO_PASSWORD (at least " + MIN_PASSWORD_LENGTH
                    + " characters) to run the demo profile.");
        }
    }
}
