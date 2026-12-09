package edu.campusai.auth;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class DemoAccounts implements UserDetailsService {
    private static final List<Account> USERS = List.of(
            new Account(1, "admin", "系统管理员", "admin"),
            new Account(2, "teacher", "演示教师", "teacher"),
            new Account(3, "student", "演示学生", "student"),
            new Account(4, "student2", "第二位演示学生", "student")
    );

    private final Map<String, Account> accounts;

    private final Map<String, String> passwordHashes;

    public DemoAccounts(PasswordEncoder encoder, String password) {
        this(encoder, password, Map.of(), false, USERS);
    }

    @Autowired
    public DemoAccounts(PasswordEncoder encoder, @Value("${campusai.dev-password}") String password,
                        Environment environment) {
        this(encoder, password, environment, activeUsers(environment));
    }

    private static List<Account> activeUsers(Environment environment) {
        if (!environment.acceptsProfiles(Profiles.of("week2-qa"))) return USERS;
        List<Account> users = new ArrayList<>(USERS);
        users.add(new Account(5, "teacher2", "第二位演示教师", "teacher"));
        return List.copyOf(users);
    }

    private DemoAccounts(PasswordEncoder encoder, String password, Environment environment, List<Account> users) {
        this(encoder, password, configuredPasswords(environment, users),
                environment.acceptsProfiles(Profiles.of("week2-qa"))
                        || environment.getProperty("campusai.public-demo", Boolean.class, false), users);
    }

    private DemoAccounts(PasswordEncoder encoder, String password,
                         Map<String, String> configuredPasswords, boolean publicDemo, List<Account> users) {
        this.accounts = users.stream().collect(Collectors.toUnmodifiableMap(Account::userName, Function.identity()));
        if (publicDemo) {
            validatePublicPasswords(configuredPasswords, password, users);
        }
        this.passwordHashes = users.stream().collect(Collectors.toUnmodifiableMap(
                Account::userName,
                account -> encoder.encode(configuredPasswords.getOrDefault(account.userName(), password))));
    }

    private static Map<String, String> configuredPasswords(Environment environment, List<Account> users) {
        Map<String, String> passwords = new LinkedHashMap<>();
        for (Account account : users) {
            String password = environment.getProperty("campusai.demo-passwords." + account.userName());
            if (password != null && !password.isBlank()) {
                passwords.put(account.userName(), password);
            }
        }
        return passwords;
    }

    private static void validatePublicPasswords(Map<String, String> passwords, String devPassword, List<Account> users) {
        Set<String> distinctPasswords = new HashSet<>();
        for (Account account : users) {
            String property = "campusai.demo-passwords." + account.userName();
            String password = passwords.get(account.userName());
            if (password == null || password.length() < 16) {
                throw new IllegalStateException("Public demo requires " + property
                        + " to be explicitly configured with at least 16 characters.");
            }
            if (password.equals(devPassword)) {
                throw new IllegalStateException("Public demo requires " + property
                        + " to differ from campusai.dev-password.");
            }
            if (!distinctPasswords.add(password)) {
                throw new IllegalStateException("Public demo requires a distinct password for each demo account.");
            }
        }
    }

    public Account find(String username) {
        return lookup(username).orElseThrow(() -> new UsernameNotFoundException("账号不存在"));
    }

    Optional<Account> lookup(String username) {
        return Optional.ofNullable(accounts.get(username));
    }

    List<Account> configuredAccounts() {
        return List.copyOf(accounts.values());
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        Account account = find(username);
        return User.withUsername(account.userName())
                .password(passwordHashes.get(account.userName()))
                .roles(account.role())
                .build();
    }

    public record Account(long userId, String userName, String nickName, String role) {
    }
}
