package cc.guyimaple.project.babata.task.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import lombok.RequiredArgsConstructor;

/** 按步骤下载外部文件目录中的交付物，同时兼容历史链接。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="babata.creative.directory")
public class FileAssetController {
    private final cc.guyimaple.project.babata.task.service.RenderService renders;

    /** 按当前账户和步骤校验归属，流式返回附件或对应的校验清单。 */
    @GetMapping({"/steps/{step}/attachments/{part:asset|qa}", "/creative/{step}/{part:asset|qa}"})
    public ResponseEntity<org.springframework.core.io.Resource> download(@PathVariable("step") long step,
                                                                        @PathVariable("part") String part) {
        var path = renders.download(step,part.equals("qa"));
        return ResponseEntity.ok().header("Content-Disposition","attachment; filename="+path.getFileName())
                .header("Cache-Control","private, no-store")
                .body(new org.springframework.core.io.FileSystemResource(path));
    }

}
