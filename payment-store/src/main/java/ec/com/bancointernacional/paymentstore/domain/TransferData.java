package ec.com.bancointernacional.paymentstore.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

public record TransferData(
        String sourceAccount, String destinationAccount, String destinationBankCode,
        BigDecimal amount, String currency
) {
    private static final Pattern ACCOUNT = Pattern.compile("[0-9]+");
    private static final Pattern BANK_CODE = Pattern.compile("\\S");

    public TransferData {
        if (!isAccount(sourceAccount) || !isAccount(destinationAccount) || !"USD".equals(currency)
                || (destinationBankCode != null && !BANK_CODE.matcher(destinationBankCode).find())
                || amount == null || amount.signum() <= 0 || amount.scale() > 2
                || amount.precision() - amount.scale() > 17) {
            throw new IllegalArgumentException("Datos de transferencia inválidos");
        }
        amount = amount.setScale(2);
    }

    public boolean equivalentTo(TransferData other) {
        return sourceAccount.equals(other.sourceAccount)
                && destinationAccount.equals(other.destinationAccount)
                && Objects.equals(destinationBankCode, other.destinationBankCode)
                && amount.compareTo(other.amount) == 0
                && currency.equals(other.currency);
    }

    private static boolean isAccount(String account) {
        return account != null && ACCOUNT.matcher(account).matches();
    }
}
