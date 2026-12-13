package ec.com.bancointernacional.coreadapter.domain;

import java.util.Optional;

public record RecordedTransfer(String coreReference, AccountNumber sourceAccount, AccountNumber destinationAccount,
                               Optional<BankCode> destinationBankCode, UsdAmount amount, OffsetTimestamp executedAt) {
}
