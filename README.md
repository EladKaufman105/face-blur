# Face embedding model for grouping the tracks of one person

`face_recognition_sface_2021dec.onnx`: SFace (MobileFaceNet trained with the sigmoid-constrained
hypersphere loss) from the OpenCV Zoo, https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface
(opencv_zoo commit 48b10fa505aeb51fbd127fc60a5c660040e823b7), paper https://arxiv.org/abs/2205.12010,
original code https://github.com/zhongyy/SFace. Licensed Apache-2.0 (`LICENSE-Apache-2.0.txt`, the
OpenCV Zoo's own file for this directory). Copyright (C) 2021 Shenzhen Institute of Artificial
Intelligence and Robotics for Society.

Unchanged: the file is byte for byte the OpenCV Zoo's (38696353 bytes, sha256
0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79; the Zoo keeps it in Git LFS).
Input: 1 x 3 x 112 x 112, RGB, values 0..255 as they are (no mean, no scale), the face aligned on the
five landmarks (YuNet's order) onto the ArcFace template. Output: a 128-dim embedding (`fc1`); compare
with cosine similarity.
