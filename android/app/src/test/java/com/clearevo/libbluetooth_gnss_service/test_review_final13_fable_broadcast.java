package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Final review round 13 (reviewer Fable), F2 (minor): Android's org.json is not the JVM tests' org.json.
 *
 * bluetooth_gnss_service.onPositionUpdate builds the PARSED_NMEA_UPDATE broadcast (other apps: Tasker and the like)
 * with `jo.put(k, params_map.get(k))`. Three of the parser's values are lists and maps (jsonToMap made ArrayList /
 * HashMap of them): `sats`, `pos_by_sys`, `used_prns`. The JVM tests run on org.json:json 20240303 (build.gradle
 * testImplementation), whose writer turns a Map into an object and a Collection into an array, and the phase 0
 * golden bm_golden/broadcast_contract.txt pins them so ("sats: JSONArray", "pos_by_sys: JSONObject", "used_prns:
 * JSONObject"). Android's own org.json does neither: JSONObject.put(String, Object) stores the value as it is
 * (libcore json/src/main/java/org/json/JSONObject.java, put: no wrap) and JSONStringer.value(Object) writes anything
 * that is not a JSONObject, JSONArray, Boolean, Number or null as `string(value.toString())` (JSONStringer.java,
 * value(Object)). On a phone the broadcast therefore carries "sats":"[{sys=GP, prn=5, ...}]" - one JSON string holding
 * Java's toString text, which no JSON reader can take apart - where the pinned contract says an array.
 * Likelihood: low (only an automation that reads those three keys; the plain values are right). The platform
 * behaviour is read in AOSP's source (main branch, 2026-12-22); not run on a phone.
 *
 * The JVM cannot show the phone's text (its org.json writes the nested form), so the check is on the source: the
 * values must reach the JSONObject as JSON values (JSONObject.wrap, new JSONObject(map) / new JSONArray(list), or
 * the app's own writer), never raw.
 *
 * Run: cd android && ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_review_final13_fable_broadcast'
 */
public class test_review_final13_fable_broadcast {
    static File app() {
        return new File("src/main").isDirectory() ? new File(".") : new File("app");
    }

    static String read(String rel) throws Exception {
        return new String(Files.readAllBytes(new File(app(), rel).toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void premise_the_pinned_broadcast_has_lists_and_maps() throws Exception {
        final String golden = read("src/test/resources/bm_golden/broadcast_contract.txt");
        final String parsed = golden.substring(golden.indexOf("# PARSED_NMEA_UPDATE"));
        assertTrue(parsed.contains("\nsats: JSONArray"));
        assertTrue(parsed.contains("\npos_by_sys: JSONObject"));
        assertTrue(parsed.contains("\nused_prns: JSONObject"));
        final String svc = read("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java");
        assertTrue("jsonToMap gives the service plain maps and lists for them",
                svc.contains("map.put(key, jsonToMap((JSONObject) value));") && svc.contains("map.put(key, jsonToList((JSONArray) value));"));
    }

    @Test
    public void f2_lists_and_maps_do_not_go_raw_into_the_broadcast_json() throws Exception {
        final String svc = read("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java");
        final int send = svc.indexOf("broadcast_if_sending(PARSED_NMEA_UPDATE_INTENT_ACTION, jo.toString())");
        assertTrue("premise: the broadcast is made of a JSONObject's text", send > 0);
        final int from = svc.lastIndexOf("JSONObject jo = new JSONObject();", send);
        assertTrue(from > 0 && send - from < 2000);
        final String build = svc.substring(from, send);
        assertFalse("onPositionUpdate puts the parser's values into the broadcast's JSONObject as they are"
                + " (jo.put(k, params_map.get(k))). Android's org.json writes a HashMap or ArrayList as a quoted string of its"
                + " toString(): on a phone \"sats\", \"pos_by_sys\" and \"used_prns\" are not the array and objects"
                + " bm_golden/broadcast_contract.txt pins (the JVM's org.json nests them, so no JVM test sees it)",
                build.replaceAll("\\s+", "").contains("jo.put(k,params_map.get(k))"));
    }
}
