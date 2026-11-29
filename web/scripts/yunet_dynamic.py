"""YuNet with any input size (multiple of 32), from the app's own file.

The OpenCV Zoo's YuNet 2023mar declares a fixed 1x3x640x640 input, but the graph itself is shape
agnostic: its Reshape nodes take -1 and its Resize nodes scale by 2. OpenCV's FaceDetectorYN
relies on that (setInputSize). ONNX Runtime only checks the declared dimensions, so this script
makes them symbolic (height, width) and the outputs' anchor counts dynamic. The weights and nodes
are untouched: the result is the same detector at any frame size, as the app runs it.

Usage: yunet_dynamic.py <face_detection_yunet_2023mar.onnx> <out.onnx>
"""
import sys

import onnx

src, out = sys.argv[1], sys.argv[2]
m = onnx.load(src)
(inp,) = m.graph.input
dims = inp.type.tensor_type.shape.dim
assert [d.dim_value for d in dims] == [1, 3, 640, 640], 'expected the 640 x 640 YuNet'
dims[2].ClearField('dim_value')
dims[2].dim_param = 'height'
dims[3].ClearField('dim_value')
dims[3].dim_param = 'width'
for o in m.graph.output:
    d = o.type.tensor_type.shape.dim[1]
    d.ClearField('dim_value')
    d.dim_param = 'anchors_' + o.name
# Inferred shapes inside the graph would still say 640: drop them.
del m.graph.value_info[:]
onnx.checker.check_model(m)
onnx.save(m, out)
