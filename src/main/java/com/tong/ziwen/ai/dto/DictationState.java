package com.tong.ziwen.ai.dto;

import java.util.ArrayList;
import java.util.List;

import lombok.Data;

/**
 * 一次听写的全部服务端状态：听写是"多步有状态交互"。
 *
 * <p>状态整体序列化成 JSON 存 Redis（key 为 {@code ziwen:dictation:parentId:childId}），
 * 一个娃同时最多一场。服务重启、页面刷新继续</p>
 */
@Data
public class DictationState {

    /** 按课听字时的课序；家长词表开场落 0（前端显示"家长词表"）。 */
    private int lessonNo;

    /** 版次：从生字表带过来，报词页可标注来源课本。 */
    private String edition;

    /** 本场全部词，顺序即报词顺序。报词阶段只下发当前词的拼音。 */
    private List<DictationWord> words = new ArrayList<>();

    /** 报词进度：当前报到的词下标。整个报词阶段唯一的"游标"。 */
    private int currentIndex;

    /**
     * 这场是否报完：最后一个词上报完置位，投影随之从"只给当前拼音"
     * 切换成"放出全量词与拼音"的答案页。"重新听"游标归零、清掉它再走一遍。
     */
    private boolean finished;
}
