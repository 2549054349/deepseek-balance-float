package com.handmade.dsbal;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 只认 DeepSeek 官方接口，地址写死：
 *   GET https://api.deepseek.com/user/balance
 * 没有任何让用户填「中转地址」的入口。
 */
public class DeepSeekApi {

    public static final String HOST = "https://api.deepseek.com";
    public static final String PATH_BALANCE = "/user/balance";

    public static class Balance {
        public boolean available;
        public String currency = "CNY";
        public String total = "0";
        public String granted = "0";
        public String toppedUp = "0";

        public String symbol() {
            return "USD".equalsIgnoreCase(currency) ? "$" : "¥";
        }

        public String shortText() {
            return symbol() + trimZero(total);
        }

        private static String trimZero(String s) {
            try {
                double d = Double.parseDouble(s);
                if (d >= 100) return String.format(java.util.Locale.US, "%.0f", d);
                return String.format(java.util.Locale.US, "%.2f", d);
            } catch (Exception e) {
                return s;
            }
        }
    }

    public static Balance fetch(String apiKey) throws Exception {
        if (apiKey == null || !apiKey.startsWith("sk-")) {
            throw new IllegalArgumentException("Key 不对：官方 Key 是 sk- 开头的");
        }
        HttpURLConnection c = (HttpURLConnection) new URL(HOST + PATH_BALANCE).openConnection();
        try {
            c.setRequestMethod("GET");
            c.setRequestProperty("Authorization", "Bearer " + apiKey);
            c.setRequestProperty("Accept", "application/json");
            c.setConnectTimeout(6000);
            c.setReadTimeout(10000);
            c.setUseCaches(false);
            c.setRequestProperty("Connection", "close");
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = readAll(in);
            if (code == 401) throw new IllegalStateException("Key 无效或已被删除（401）");
            if (code == 402) throw new IllegalStateException("账户余额不足（402）");
            if (code >= 400) throw new IllegalStateException("HTTP " + code + "：" + brief(body));

            JSONObject o = new JSONObject(body);
            Balance b = new Balance();
            b.available = o.optBoolean("is_available", false);
            JSONArray arr = o.optJSONArray("balance_infos");
            if (arr != null && arr.length() > 0) {
                // 接口按币种给多条（人民币账户一般只有 CNY，但海外账户会带 USD）。
                // 固定取第 0 条会显示成 $0.00，这里优先取 CNY
                JSONObject info = arr.getJSONObject(0);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject cand = arr.optJSONObject(i);
                    if (cand != null && "CNY".equalsIgnoreCase(cand.optString("currency", ""))) {
                        info = cand;
                        break;
                    }
                }
                b.currency = info.optString("currency", "CNY");
                b.total = info.optString("total_balance", "0");
                b.granted = info.optString("granted_balance", "0");
                b.toppedUp = info.optString("topped_up_balance", "0");
            }
            return b;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            return sb.toString();
        }
    }

    private static String brief(String s) {
        if (s == null) return "";
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }
}