package org.aiagent.zsb.agent_backend.location;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 离线定位换算：拿到浏览器给的经纬度，按最近城市判定所在市州。
 * 不依赖任何第三方地图接口（内网环境调不通），四川 21 个市州的坐标写死在表里够用。
 */
@Service
public class LocationService {

    private record City(String name, double lat, double lng) {}

    private static final City[] SICHUAN = {
        new City("成都市", 30.66, 104.07),
        new City("自贡市", 29.35, 104.78),
        new City("攀枝花市", 26.58, 101.72),
        new City("泸州市", 28.87, 105.44),
        new City("德阳市", 31.13, 104.40),
        new City("绵阳市", 31.47, 104.68),
        new City("广元市", 32.44, 105.84),
        new City("遂宁市", 30.53, 105.59),
        new City("内江市", 29.58, 105.06),
        new City("乐山市", 29.55, 103.76),
        new City("南充市", 30.84, 106.11),
        new City("眉山市", 30.05, 103.83),
        new City("宜宾市", 28.75, 104.77),
        new City("广安市", 30.46, 106.63),
        new City("达州市", 31.21, 107.47),
        new City("雅安市", 29.98, 103.00),
        new City("巴中市", 31.87, 106.75),
        new City("资阳市", 30.13, 104.63),
        new City("阿坝州", 31.90, 102.22),
        new City("甘孜州", 30.05, 101.96),
        new City("凉山州", 27.89, 102.26),
    };

    /** 最近市州，超过 400 公里视为不在四川 */
    public Map<String, Object> resolve(double lat, double lng) {
        City best = null;
        int bestKm = Integer.MAX_VALUE;
        for (City c : SICHUAN) {
            int km = (int) Math.round(distance(lat, lng, c.lat(), c.lng()));
            if (km < bestKm) {
                bestKm = km;
                best = c;
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        boolean inProvince = best != null && bestKm <= 400;
        result.put("province", inProvince ? "四川省" : "");
        result.put("city", inProvince && best != null ? best.name() : "");
        result.put("distanceKm", bestKm == Integer.MAX_VALUE ? null : bestKm);
        result.put("lat", lat);
        result.put("lng", lng);
        return result;
    }

    private double distance(double lat1, double lng1, double lat2, double lng2) {
        double r = 6371;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }
}
