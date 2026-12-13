package ec.com.bancointernacional.coreadapter.domain;

import java.util.Optional;

public record TransferInstruction(AccountNumber sourceAccount, AccountNumber destinationAccount,
                                  Optional<BankCode> destinationBankCode, UsdAmount amount) {
}
