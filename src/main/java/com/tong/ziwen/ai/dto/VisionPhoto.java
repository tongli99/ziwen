package com.tong.ziwen.ai.dto;

/**
 * 交给视觉模型的一张照片：字节与媒体类型成对走。
 *
 * <p>听写答卷可能一页写不下、连拍几张——多张照片就是列表里的多个元素，
 * 同一次请求一起发（content 数组里多个 image_url 段）。模型对齐的锚是
 * 编号词表，不是照片张数：它要把所有照片当成同一份答卷来认。</p>
 */
public record VisionPhoto(byte[] bytes, String contentType) {
}
