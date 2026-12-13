package app.betweenus.diary;

import java.util.Base64;
import org.json.JSONObject;

/** Account metadata is deliberately separate from the local and encrypted couple diary. */
final class AccountDetails {
    static final int MAX_AVATAR = 100_000;
    final String displayName, number, avatar;

    private AccountDetails(String displayName, String number, String avatar) {
        this.displayName = displayName;
        this.number = number;
        this.avatar = avatar;
    }

    static String name(String raw) {
        String value = raw == null ? "" : java.text.Normalizer.normalize(raw.trim(),java.text.Normalizer.Form.NFC);
        int n = value.codePointCount(0, value.length());
        if (n < 1 || n > 32)
            throw new IllegalArgumentException("用户名需要 1–32 个字符。");
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            int type = Character.getType(cp);
            if (type == Character.CONTROL || type == Character.LINE_SEPARATOR ||
                type == Character.PARAGRAPH_SEPARATOR || type == Character.SURROGATE ||
                cp == 0x200e || cp == 0x200f || (cp >= 0x202a && cp <= 0x202e) ||
                (cp >= 0x2066 && cp <= 0x2069) || cp == 0x061c)
                throw new IllegalArgumentException("用户名不能包含控制字符。");
            i += Character.charCount(cp);
        }
        return value;
    }

    static String number(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (!value.matches("[1-9][0-9]{5,11}"))
            throw new IllegalArgumentException("伴侣 ID 需要 6–12 位数字，不能以 0 开头。");
        return value;
    }

    static String identifier(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.matches("[0-9]+")) return number(value);
        if (value.isEmpty()) throw new IllegalArgumentException("请输入伴侣 ID 或旧版登录名。");
        return SharedCipher.username(value);
    }

    static boolean needsOnboarding(boolean updated, boolean savedDiary, boolean previouslySignedIn) {
        // Never impose a network requirement on an existing offline diary.
        return !updated && !savedDiary && !previouslySignedIn;
    }

    static AccountDetails create(String name, String number, String avatar) {
        return new AccountDetails(name(name), number(number), checkedAvatar(avatar));
    }

    static AccountDetails read(JSONObject response) throws Exception {
        if (!response.has("displayName") || !response.has("accountNumber") || !response.has("avatar"))
            throw new SyncPilot.Problem(200,"unexpected_response");
        String avatar = response.isNull("avatar") ? null : response.getString("avatar");
        if (response.isNull("displayName") && response.isNull("accountNumber") && avatar == null)
            return new AccountDetails(null,null,null);
        return create(response.getString("displayName"), response.getString("accountNumber"), avatar);
    }

    JSONObject wire() throws Exception {
        return new JSONObject().put("displayName",displayName).put("accountNumber",number)
            .put("avatar",avatar == null ? JSONObject.NULL : avatar);
    }
    boolean complete() { return number != null; }

    static String checkedAvatar(String avatar) {
        if (avatar == null) return null;
        if (avatar.length() < 20 || avatar.length() > MAX_AVATAR)
            throw invalidAvatar();
        byte[] data;
        try { data = Base64.getDecoder().decode(avatar); }
        catch (IllegalArgumentException e) { throw invalidAvatar(); }
        if (data.length < 4 || (data[0]&255) != 255 || (data[1]&255) != 216 ||
            (data[data.length-2]&255) != 255 || (data[data.length-1]&255) != 217 ||
            !Base64.getEncoder().encodeToString(data).equals(avatar))
            throw invalidAvatar();
        return avatar;
    }

    private static IllegalArgumentException invalidAvatar() {
        return new IllegalArgumentException("头像必须是有效的小尺寸 JPEG 图片。");
    }
}
