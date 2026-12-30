package org.aiagent.zsb.agent_backend.web;

import java.util.Map;
import org.aiagent.zsb.agent_backend.location.LocationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 定位换算：浏览器拿到经纬度后由后端判市州。 */
@RestController
@RequestMapping("/api")
public class LocationController {

    private final LocationService location;

    public LocationController(LocationService location) {
        this.location = location;
    }

    @GetMapping("/location")
    public Map<String, Object> resolve(@RequestParam double lat, @RequestParam double lng) {
        return location.resolve(lat, lng);
    }
}
