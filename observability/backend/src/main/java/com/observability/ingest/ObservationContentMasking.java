package com.observability.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Governs observation content at ingestion and before query results leave the platform. */
final class ObservationContentMasking {
    private static final String HIDDEN = "[已隐藏]";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectReader READER = JSON.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final int MAX_DEPTH = 32;

    private static final Set<String> SECRET_FIELDS = Set.of(
            "password", "passwd", "pin", "cvv", "cvc", "cvv2", "cvc2", "otp", "otpcode", "secret",
            "token", "accesstoken", "refreshtoken", "idtoken", "authorization", "proxyauthorization",
            "cookie", "setcookie", "apikey", "xapikey", "clientsecret", "privatekey", "track1", "track2",
            "verificationcode", "securitycode", "transactionpassword", "paymentpassword",
            "密码", "支付密码", "交易密码", "验证码", "密钥", "私钥", "动态口令");
    private static final Set<String> CONTACT_FIELDS = Set.of(
            "address", "homeaddress", "mailingaddress", "birthdate", "dateofbirth",
            "latitude", "longitude", "locationcoordinates", "家庭住址", "住址", "出生日期");
    private static final Set<String> NAME_FIELDS = Set.of(
            "fullname", "realname", "customername", "username", "accountname",
            "payee", "payeename", "recipientname", "姓名", "客户姓名", "收款人姓名");
    private static final Set<String> EMAIL_FIELDS = Set.of("email", "emailaddress", "邮箱", "电子邮箱");
    private static final Set<String> PHONE_FIELDS = Set.of(
            "phone", "phonenumber", "mobile", "mobilenumber", "telephone", "手机号", "手机号码", "联系电话");
    private static final Set<String> ID_FIELDS = Set.of(
            "idcard", "idcardnumber", "idcardno", "nationalid", "identityno", "idnumber",
            "certno", "passport", "passportno", "身份证", "身份证号", "证件号");
    private static final Set<String> ACCOUNT_FIELDS = Set.of(
            "bankaccount", "accountno", "accountnumber", "accountnum", "bankaccountno", "debitaccount",
            "creditaccount", "cardno", "cardnumber", "bankcard", "bankcardno", "pan", "payeeaccount",
            "银行卡号", "银行账号", "尾号", "账户号", "收款账号", "扣款账号");
    private static final Set<String> SUBJECT_FIELDS = Set.of(
            "userid", "useridtoken", "customerid", "customeridtoken", "clientid", "客户号", "客户编号");
    private static final Set<String> FINANCE_FIELDS = Set.of(
            "amount", "balance", "availablebalance", "estimatedshares", "预计份额", "purchaseamount", "creditlimit", "availablecredit",
            "transactionamount", "transferamount", "paymentamount", "income", "assetamount", "debt",
            "金额", "交易金额", "购买金额", "余额", "可用余额", "额度", "收入");
    private static final Pattern EMAIL = Pattern.compile(
            "(?i)(?<![a-z0-9._%+-])([a-z0-9])[a-z0-9._%+-]{0,63}(@[a-z0-9.-]{1,255}\\.[a-z]{2,63})");
    private static final Pattern BEARER = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])(?:Bearer|Basic)\\h+[A-Za-z0-9._~+/=-]+");
    private static final Pattern CREDENTIAL_ASSIGNMENT = Pattern.compile(
            "(?im)((?<![A-Za-z0-9])(?:api[_. -]?key|x[_.-]?api[_. -]?key|password|passwd|"
            + "client[_. -]?secret|access[_. -]?token|refresh[_. -]?token|secret|authorization|"
            + "cookie|otp|cvv2?|cvc2?|pin|支付密码|交易密码|密码|验证码|密钥)[\"']?\\h*[:=：]\\h*)"
            + "(?:\"(?:\\\\.|[^\"\\\\])*+\"|'(?:\\\\.|[^'\\\\])*+'|[^\\r\\n,;}]+)");
    private static final Pattern FINANCE_TEXT = Pattern.compile(
            "(?i)((?<![A-Za-z])(?:\\p{Sc}|(?:交易金额|购买金额|转账金额|金额|可用余额|余额|额度|预计份额|"
            + "amount|balance|credit\\s*limit)\\s*[:=：]?\\s*|(?:CNY|RMB)\\s*))"
            + "([+-]?[0-9][0-9,]*(?:\\.[0-9]+)?)"
            + "|([+-]?[0-9][0-9,]*(?:\\.[0-9]+)?)(\\s*元)");
    private static final Pattern PRIVATE_KEY = Pattern.compile(
            "(?is)-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----.*?(?:-----END (?:[A-Z0-9]+ )*PRIVATE KEY-----|\\z)");
    private static final Pattern FORMATTED_PHONE = Pattern.compile(
            "(?<![0-9])(?:\\+?86[ -]?)?(1[3-9][0-9])[ -]?[0-9]{4}[ -]?([0-9]{4})(?![0-9])");
    private static final Pattern FORMATTED_CARD = Pattern.compile(
            "(?<![A-Za-z0-9])(?:[0-9]{4}[ -]){3}[0-9]{4}(?![A-Za-z0-9])");
    private static final Pattern ASCII_DIGITS = Pattern.compile("[0-9]{4,32}");

    private ObservationContentMasking() {}

    private enum Field { GENERAL, SECRET, CONTACT, NAME, EMAIL, PHONE, ID, ACCOUNT, SUBJECT, FINANCE, AVAILABLE }

    private static Field classify(String key) {
        if (key == null || key.isEmpty()) return Field.GENERAL;
        String normalized = key.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]", "");
        String suffix = key.substring(key.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{Nd}]", "");
        if (SECRET_FIELDS.contains(normalized) || SECRET_FIELDS.contains(suffix)
                || normalized.endsWith("apikey") || normalized.endsWith("password")) return Field.SECRET;
        if (SUBJECT_FIELDS.contains(normalized)) return Field.SUBJECT;
        if (CONTACT_FIELDS.contains(normalized) || CONTACT_FIELDS.contains(suffix)) return Field.CONTACT;
        if (NAME_FIELDS.contains(normalized)) return Field.NAME;
        if (EMAIL_FIELDS.contains(normalized) || EMAIL_FIELDS.contains(suffix)) return Field.EMAIL;
        if (PHONE_FIELDS.contains(normalized) || PHONE_FIELDS.contains(suffix)) return Field.PHONE;
        if (ID_FIELDS.contains(normalized) || ID_FIELDS.contains(suffix)) return Field.ID;
        if (ACCOUNT_FIELDS.contains(normalized) || ACCOUNT_FIELDS.contains(suffix)) return Field.ACCOUNT;
        if ("available".equals(suffix)) return Field.AVAILABLE;
        if (FINANCE_FIELDS.contains(normalized) || FINANCE_FIELDS.contains(suffix)) return Field.FINANCE;
        return Field.GENERAL;
    }

    static boolean isCredentialKey(String key) {
        return classify(key) == Field.SECRET;
    }

    static String value(IngestMaskingPolicy base, String key, String raw, boolean enhanced) {
        if (raw == null || raw.isEmpty() || IngestMaskingPolicy.isTechnicalNanosecondValue(key, raw)) return raw;
        return scalar(base, classify(key), raw, enhanced, 0);
    }

    static JsonNode tree(IngestMaskingPolicy base, String key, JsonNode raw, boolean enhanced) {
        Field field = classify(key);
        if (field == Field.GENERAL || field == Field.FINANCE && !enhanced) return node(base, raw, enhanced, 0);
        return fieldNode(base, field, raw, enhanced, 0);
    }

    private static JsonNode fieldNode(IngestMaskingPolicy base, Field field, JsonNode raw,
                                      boolean enhanced, int depth) {
        if (raw == null || raw.isNull()) return raw;
        if (field == Field.AVAILABLE && (!enhanced || raw.isBoolean() || raw.isContainerNode())) {
            return node(base, raw, enhanced, depth);
        }
        if (raw.isContainerNode()) return JSON.getNodeFactory().textNode(HIDDEN);
        return JSON.getNodeFactory().textNode(scalar(base, field, raw.asText(), enhanced, depth));
    }

    private static JsonNode node(IngestMaskingPolicy base, JsonNode raw, boolean enhanced, int depth) {
        if (raw == null || raw.isNull()) return raw;
        if (depth > MAX_DEPTH) return JSON.getNodeFactory().textNode(HIDDEN);
        if (raw.isObject()) {
            var result = JSON.createObjectNode();
            raw.fields().forEachRemaining(entry -> {
                Field field = classify(entry.getKey());
                if (field == Field.SECRET) return;
                JsonNode value = entry.getValue();
                String label = freeText(base, entry.getKey(), false);
                if (field == Field.GENERAL || field == Field.FINANCE && !enhanced) {
                    result.set(label, node(base, value, enhanced, depth + 1));
                } else {
                    result.set(label, fieldNode(base, field, value, enhanced, depth + 1));
                }
            });
            return result;
        }
        if (raw.isArray()) {
            var result = JSON.createArrayNode();
            for (JsonNode item : raw) result.add(node(base, item, enhanced, depth + 1));
            return result;
        }
        if (raw.isTextual() || raw.isNumber()) {
            String masked = scalar(base, Field.GENERAL, raw.asText(), enhanced, depth);
            if (!masked.equals(raw.asText())) return JSON.getNodeFactory().textNode(masked);
        }
        return raw;
    }

    private static String scalar(IngestMaskingPolicy base, Field field, String text, boolean enhanced, int depth) {
        if (depth > MAX_DEPTH) return HIDDEN;
        if (field == Field.SECRET || field == Field.CONTACT || field == Field.FINANCE && enhanced) return HIDDEN;
        if (text.isBlank()) return text;
        // Some account providers use "available" for a numeric balance. Keep availability flags intact.
        if (field == Field.AVAILABLE && enhanced && text.strip().matches("[+-]?[0-9][0-9,]*(?:[.][0-9]+)?")) return HIDDEN;
        if (field == Field.SUBJECT) return IngestMaskingPolicy.stableUserToken(text);
        if (field == Field.NAME) return text.matches("(?U)\\p{L}\\*{1,3}") ? text
                : text.codePoints().allMatch(c -> Character.isLetter(c) || c == ' ')
                    ? text.substring(0, text.offsetByCodePoints(0, 1)) + "**" : HIDDEN;
        if (field == Field.ACCOUNT) return lastFour(text);
        if (field == Field.ID) return lastFour(text);
        if (field == Field.PHONE) {
            String plain = text.replaceAll("[ +()-]", "").replaceFirst("^86(?=1[3-9][0-9]{9}$)", "");
            if (IngestMaskingPolicy.PHONE.matcher(plain).matches()) return base.maskText(plain);
            return plain.matches("1[3-9][0-9]\\*{4}[0-9]{4}") ? plain : HIDDEN;
        }
        if (field == Field.EMAIL) {
            if (text.matches("(?i)[a-z0-9]\\*{3}@[a-z0-9.-]+\\.[a-z]{2,63}")) return text;
            return EMAIL.matcher(text).matches() ? EMAIL.matcher(text).replaceFirst("$1***$2") : HIDDEN;
        }
        String json = text.strip();
        if (json.isEmpty()) return text;
        boolean fenced = json.startsWith("```") && json.endsWith("```") && json.length() > 6;
        if (fenced) json = json.substring(3, json.length() - 3).replaceFirst("(?i)^json", "").strip();
        if (json.startsWith("{") || json.startsWith("[")) {
            try {
                JsonNode parsed = READER.readTree(json);
                if (parsed != null && parsed.isContainerNode()) {
                    JsonNode masked = node(base, parsed, enhanced, depth + 1);
                    return masked.equals(parsed) ? text : JSON.writeValueAsString(masked);
                }
            } catch (JsonProcessingException malformed) {
                // Plain-text prompts often start with a role marker or a partial JSON record.
            }
        }
        return freeText(base, text, enhanced);
    }

    private static String lastFour(String raw) {
        if (raw.matches("\\*{4}[0-9]{3}[0-9Xx]|\\*{4}[0-9]{4}")) return raw;
        String digits = raw.replaceAll("[ -]", "");
        if (ASCII_DIGITS.matcher(digits).matches() || digits.matches("[0-9]{17}[Xx]")) {
            return "****" + digits.substring(digits.length() - 4);
        }
        return HIDDEN;
    }

    private static String freeText(IngestMaskingPolicy base, String raw, boolean enhanced) {
        String text = PRIVATE_KEY.matcher(raw).replaceAll(HIDDEN);
        text = CREDENTIAL_ASSIGNMENT.matcher(text).replaceAll("$1" + HIDDEN);
        text = BEARER.matcher(text).replaceAll(HIDDEN);
        text = EMAIL.matcher(text).replaceAll("$1***$2");
        text = FORMATTED_CARD.matcher(text).replaceAll(result -> {
            String compact = result.group().replaceAll("[ -]", "");
            return Matcher.quoteReplacement(lastFour(compact));
        });
        text = base.maskText(text);
        text = FORMATTED_PHONE.matcher(text).replaceAll("$1****$2");
        if (!enhanced) return text;
        return FINANCE_TEXT.matcher(text).replaceAll(result -> Matcher.quoteReplacement(result.group(1) != null
                ? result.group(1) + HIDDEN : HIDDEN + result.group(4)));
    }
}

