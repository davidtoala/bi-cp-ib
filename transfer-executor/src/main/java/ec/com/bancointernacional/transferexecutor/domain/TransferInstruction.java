package ec.com.bancointernacional.transferexecutor.domain;

import java.util.regex.Pattern;

public record TransferInstruction(String sourceAccount, String destinationAccount, String destinationBankCode,
                                  String amount, String currency) {
    private static final Pattern ACCOUNT = Pattern.compile("[0-9]+");
    private static final Pattern AMOUNT = Pattern.compile("0*[0-9]{1,17}([.][0-9]{1,2})?");
    private static final Pattern ZERO = Pattern.compile("0+([.]0{1,2})?");
    private static final Pattern NON_WHITESPACE = Pattern.compile("\\S", Pattern.UNICODE_CHARACTER_CLASS);

    public TransferInstruction {
        if (!ACCOUNT.matcher(sourceAccount).matches() || !ACCOUNT.matcher(destinationAccount).matches()
                || !AMOUNT.matcher(amount).matches() || ZERO.matcher(amount).matches() || !"USD".equals(currency)
                || destinationBankCode != null && !NON_WHITESPACE.matcher(destinationBankCode).find()) {
            throw new IllegalArgumentException("Datos de transferencia inválidos");
        }
    }
}
