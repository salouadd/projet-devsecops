package com.banking.corebanking.internal;

import com.banking.corebanking.account.Account;
import com.banking.corebanking.account.AccountRepository;
import com.banking.corebanking.account.TechnicalAccounts;
import com.banking.corebanking.transaction.Transaction;
import com.banking.corebanking.transaction.TransactionRepository;
import com.banking.corebanking.transaction.TransactionType;
import com.banking.corebanking.transfer.TransferRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Entrées d'argent d'un client sur tous ses comptes (dépôts et virements reçus), pour le Coach (étape 8).
 */
@Service
public class InflowService {

    /** Le Coach demande 90 jours ; on refuse de remonter plus loin qu'un peu plus d'un an. */
    static final int MAX_DAYS = 400;
    /** Garde-fou de volume : jamais plus de 1000 lignes par appel. */
    static final int MAX_ITEMS = 1000;

    private static final List<TransactionType> CREDITS = List.of(TransactionType.DEPOSIT, TransactionType.TRANSFER_CREDIT);

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final TransferRepository transferRepository;
    private final Clock clock;

    @Autowired
    public InflowService(AccountRepository accountRepository, TransactionRepository transactionRepository,
                         TransferRepository transferRepository) {
        this(accountRepository, transactionRepository, transferRepository, Clock.systemUTC());
    }

    InflowService(AccountRepository accountRepository, TransactionRepository transactionRepository,
                  TransferRepository transferRepository, Clock clock) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.transferRepository = transferRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<InflowItem> inflows(UUID customerId, LocalDate since) {
        LocalDate today = LocalDate.now(clock);
        if (since == null || since.isAfter(today) || since.isBefore(today.minusDays(MAX_DAYS))) {
            throw new IllegalArgumentException("since must be a date between " + today.minusDays(MAX_DAYS) + " and " + today);
        }
        List<UUID> accountIds = accountRepository.findByCustomerId(customerId).stream().map(Account::getId).toList();
        if (accountIds.isEmpty()) {
            return List.of();
        }
        return transactionRepository
                .findByAccountIdInAndTransactionTypeInAndCreatedAtGreaterThanEqualOrderByCreatedAtDesc(
                        accountIds, CREDITS, since.atStartOfDay(ZoneOffset.UTC).toInstant(),
                        PageRequest.of(0, MAX_ITEMS))
                .stream()
                .map(this::toItem)
                .flatMap(Optional::stream)
                .toList();
    }

    /**
     * Vide pour un virement venu d'un compte technique (retrait d'un coffre, remboursement SEPA) : le client récupère
     * son propre argent, ce n'est pas un revenu et le Coach ne doit pas y voir un salaire.
     */
    private Optional<InflowItem> toItem(Transaction t) {
        String label = t.getDescription();
        Optional<Account> source = t.getTransactionType() == TransactionType.TRANSFER_CREDIT
                ? sourceAccount(t.getTransferReference()) : Optional.empty();
        if (source.filter(a -> TechnicalAccounts.BANK_CUSTOMER_ID.equals(a.getCustomerId())).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(new InflowItem(t.getId().toString(), t.getAmount(),
                source.map(Account::getAccountNumber).orElse(label), label,
                t.getCreatedAt().atZone(ZoneOffset.UTC).toLocalDate(), "CREDIT"));
    }

    /** Pour un virement reçu : le compte émetteur (son numéro est affiché, comme sur un relevé bancaire). */
    private Optional<Account> sourceAccount(String transferReference) {
        try {
            return transferRepository.findById(UUID.fromString(transferReference))
                    .flatMap(transfer -> accountRepository.findById(transfer.getSourceAccountId()));
        } catch (IllegalArgumentException | NullPointerException noValidReference) {
            return Optional.empty();
        }
    }
}
