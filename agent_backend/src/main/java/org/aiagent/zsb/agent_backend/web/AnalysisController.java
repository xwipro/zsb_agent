package org.aiagent.zsb.agent_backend.web;

import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.AnalysisDto;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.AnalysisRequest;
import org.aiagent.zsb.agent_backend.analysis.AnalysisService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class AnalysisController {

    private final AnalysisService analysisService;

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    @PostMapping("/analysis")
    public AnalysisDto analyze(@RequestBody AnalysisRequest request) {
        return analysisService.analyze(request);
    }
}
