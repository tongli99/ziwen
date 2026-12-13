package com.tong.ziwen.ai.controller;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.tong.ziwen.ai.request.CustomStartRequest;
import com.tong.ziwen.ai.request.DictationOverrideRequest;
import com.tong.ziwen.ai.request.DictationStartRequest;
import com.tong.ziwen.ai.dto.DictationView;
import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.DictationLogEntry;
import com.tong.ziwen.ai.dto.MistakeEntry;
import com.tong.ziwen.ai.dto.VisionPhoto;
import com.tong.ziwen.ai.service.DictationService;
import com.tong.ziwen.ai.service.HanziService;
import com.tong.ziwen.ai.service.VisionService;
import com.tong.ziwen.common.AuthAttributes;
import com.tong.ziwen.common.Response;
import com.tong.ziwen.common.exception.BizException;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 听写接口：两种开场（按课听字 / 家长词表，错词本勾选重听也走 start-custom）→
 * 报词推进到完场出答案页 → 拍答卷交卷判分 → 结果页家长改判，“重新听”再来一轮、
 * “结束”清场回入口；外加错词本的查看与移出（v0.6.3 起）、断线恢复的
 * “问一句当前状态”和词表照片识别（无状态的 OCR 口，连拼音一起认）。
 *
 * <p>家长 id 一律取自登录态（{@code @RequestAttribute}），娃 id 沿娃→家长 归属链校验
 * 归属校验在服务层入口统一做。</p>
 */
@RestController
@RequestMapping("/api/dictation")
@RequiredArgsConstructor
public class DictationController {

    private final DictationService dictationService;
    private final HanziService hanziService;
    private final VisionService visionService;

    /** 听写可选的课：生字表里录过的课序列表。 */
    @GetMapping("/lessons")
    public Response<List<Integer>> lessons(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId) {
        return Response.ok(hanziService.listLessons());
    }

    /**
     * 拍词表照片识别（无状态，不挂娃）：老师发的听写单拍一张，认出词语列表，连拼音一起（报词页显示的拼音就是这里认的）。
     * 识别结果填进家长确认框，家长增删改后经 start-custom 开始。
     */
    @PostMapping("/wordlist-photo")
    public Response<List<DictationWord>> wordListPhoto(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @RequestParam("photo") MultipartFile photo) {
        if (photo == null || photo.isEmpty()) {
            throw new BizException("照片没传上来，重拍一张试试");
        }
        try {
            return Response.ok(visionService.recognizeWordList(
                    photo.getBytes(), photo.getContentType()));
        } catch (IOException e) {
            throw new BizException("照片没读到，重拍一张试试");
        }
    }

    /** 按课听字（生字表是条目来源）；进行中的一场时重复开场会被拒。 */
    @PostMapping("/{childId}/start")
    public Response<DictationView> start(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId,
            @Valid @RequestBody DictationStartRequest request) {
        return Response.ok(dictationService.startByLesson(parentId, childId, request.getLessonNo()));
    }

    /** 按家长词表听写。 */
    @PostMapping("/{childId}/start-custom")
    public Response<DictationView> startCustom(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId,
            @Valid @RequestBody CustomStartRequest request) {
        return Response.ok(dictationService.startByCustomWords(parentId, childId, request.getWords()));
    }

    /** 当前状态：断线恢复就靠它——页面打开先问一句"进行到哪一步了"。 */
    @GetMapping("/{childId}")
    public Response<DictationView> current(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId) {
        return Response.ok(dictationService.currentState(parentId, childId));
    }

    /** 报下一个词：页面倒计时到点自动调；最后一个词上报完，返回答案页。 */
    @PostMapping("/{childId}/next")
    public Response<DictationView> next(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId) {
        return Response.ok(dictationService.next(parentId, childId));
    }

    /** 重新听一遍：同一场、同一份词表，游标归零从头再报。 */
    @PostMapping("/{childId}/restart")
    public Response<DictationView> restart(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId) {
        return Response.ok(dictationService.restart(parentId, childId));
    }

    /** 结束这场：答案页收工、或报词中途放弃，清掉状态，入口页可开新一场。 */
    @DeleteMapping("/{childId}")
    public Response<Void> end(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId) {
        dictationService.end(parentId, childId);
        return Response.ok(null);
    }

    /**
     * 交卷判分（v0.6.2 起）：娃写好的那几页拍下来传上来（可多张，一页写不下连拍几张），逐词当场判对/错/存疑，成绩立出。
     * 照片不传或视觉没配置时，全部标存疑，家长自己点。
     */
    @PostMapping("/{childId}/submit")
    public Response<DictationView> submit(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId,
            @RequestParam(value = "photos", required = false) List<MultipartFile> photos) {
        List<VisionPhoto> answerPhotos = new ArrayList<>();
        if (photos != null) {
            for (MultipartFile photo : photos) {
                if (photo == null || photo.isEmpty()) {
                    continue;
                }
                try {
                    answerPhotos.add(new VisionPhoto(
                            photo.getBytes(), photo.getContentType()));
                } catch (IOException e) {
                    throw new BizException("照片没读到，重拍一张试试");
                }
            }
        }
        return Response.ok(dictationService.submit(parentId, childId, answerPhotos));
    }

    /** 家长改判：存疑的落定、纠正。家长的结论独立一列，机器判不改写。 */
    @PostMapping("/{childId}/override")
    public Response<DictationView> override(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId,
            @Valid @RequestBody DictationOverrideRequest request) {
        return Response.ok(dictationService.overrideVerdict(
                parentId, childId, request.getWordIndex(), request.getVerdict()));
    }

    /** 错词本（v0.6.3 起）：判错的词自动入册、在册答对出本，最近错的排最前。 */
    @GetMapping("/{childId}/mistakes")
    public Response<List<MistakeEntry>> mistakes(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId) {
        return Response.ok(dictationService.listMistakes(parentId, childId));
    }

    /** 听写记录（v0.6.3 起）：哪天听的是哪份词表，最近开的排最前，家长照它重听。 */
    @GetMapping("/{childId}/logs")
    public Response<List<DictationLogEntry>> logs(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId) {
        return Response.ok(dictationService.listLogs(parentId, childId));
    }

    /**
     * 移出错词本：家长对着本子点"已掌握了"。
     * 词在 URL 路径里，中文必须编码（前端 encodeURIComponent处理），
     * 服务端拿到的已是解码后的原文。
     */
    @DeleteMapping("/{childId}/mistakes/{hanzi}")
    public Response<Void> removeMistake(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId,
            @PathVariable String hanzi) {
        dictationService.removeMistake(parentId, childId, hanzi);
        return Response.ok(null);
    }

    /**
     * 报词读音（v0.6.1 起）：一条"词、停顿、词、停顿"的完整 wav，停顿按
     * interval 参数（毫秒）进数据，前端放完即推下一个词。
     *
     * <p>成功回 audio/wav 字节，失败一律 200 + code 非 0 的 JSON（全局异常处理器兜着）
     * 与聊天流接口同一个约定，前端按 Content-Type 区分，不是音频就静默降级。</p>
     */
    @GetMapping("/{childId}/audio")
    public ResponseEntity<byte[]> audio(
            @RequestAttribute(AuthAttributes.PARENT_ID) long parentId,
            @PathVariable long childId,
            @RequestParam int index,
            @RequestParam int interval) {
        byte[] wav = dictationService.wordAudio(parentId, childId, index, interval);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("audio/wav"))
                .body(wav);
    }
}
