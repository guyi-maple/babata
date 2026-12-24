package cc.guyimaple.project.babata.task.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import lombok.RequiredArgsConstructor;

/** 只在已配置外部文件目录时保留历史下载入口。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="babata.creative.directory")
public class FileAssetController {
    private final cc.guyimaple.project.babata.task.service.RenderService renders;

    /** 校验账户后流式下载创作主文件或对应的 QA 清单。 */
    @GetMapping("/creative/{step}/{part:asset|qa}")
    public ResponseEntity<org.springframework.core.io.Resource> download(@PathVariable("step") long step,
                                                                        @PathVariable("part") String part) {
        var path = renders.download(step,part.equals("qa"));
        return ResponseEntity.ok().header("Content-Disposition","attachment; filename="+path.getFileName())
                .header("Cache-Control","private, no-store")
                .body(new org.springframework.core.io.FileSystemResource(path));
    }

}
