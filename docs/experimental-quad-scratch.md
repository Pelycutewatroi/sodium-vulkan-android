# Tái sử dụng bộ nhớ tạm khi sắp xếp quad trong suốt

Candidate kế thừa `afe5442`, bản đang dùng trong profile chính tại thời điểm kiểm tra. Mốc `fa1e317` vẫn là đối chứng của đợt tối ưu trước. Profile chính dùng đường sort thường mặc định, render distance 5 và Fabric 0.20.0.

`TerrainBuilder.endDrawing` gọi `QuadSorter.putSortedQuadIndices(TerrainBuilder, ...)` khi build hoặc resort chunk trong suốt. Với trạng thái thường, đường này từng cấp phát lại mảng khoảng cách và thứ tự quad mỗi lần, cộng với mảng hỗ trợ của sort. Thay đổi mở rộng `QuadSortWorkspace` có sẵn của đường compact sang trạng thái thường. Công thức khoảng cách, quy tắc chọn radix/merge, tie order và thao tác ghi index giữ nguyên. Cache riêng cho mỗi builder và nằm ngoài dữ liệu trạng thái được công bố. Mức giữ tối đa khoảng 68 KiB payload mỗi builder đã đi qua một lần radix ở ngưỡng 4.096 quad. Trường hợp lớn hơn dùng đường cấp phát cũ. Thay đổi tự áp dụng cho đường sort thường.

## Đối chiếu upstream

- VulkanMod `087ef24` vẫn tạo mảng theo lần gọi ở overload nhận `TerrainBuilder`. Đây là thay đổi vòng đời mảng scratch trong hot path của fork Android. [VulkanMod QuadSorter](https://github.com/xCollateral/VulkanMod/blob/087ef24e58e5522dec5ccb44f279768786bfb6da/src/main/java/net/vulkanmod/render/vertex/QuadSorter.java)
- Sodium 0.8.15, `2acb1f8`, dùng `DynamicTopoData` và sorter gắn với dữ liệu hình học. Candidate không thay thuật toán translucent sorting của fork bằng hệ thống topo/BSP. [Sodium DynamicTopoData](https://github.com/CaffeineMC/sodium/blob/2acb1f86e56ab0109cca8d63d6f8c88825b20e68/common/src/main/java/net/caffeinemc/mods/sodium/client/render/chunk/translucent_sorting/data/DynamicTopoData.java)
- Bỏ store của depth attachment chính bị loại. `DefaultMainPass` có pass tải lại depth, `VkCommandEncoder` có đường bind/copy và `Framebuffer` tạo depth image với quyền sampled/transfer. Chưa có cơ sở để đổi hợp đồng này.

## Cổng kiểm thử CI

`quadScratchCheck` đi qua `TerrainBuilder.endDrawing` với mesh nén và trạng thái resort. Nó đối chiếu từng index với một stable sort độc lập, kiểm guard cuối vùng ghi và yêu cầu tối đa 256 byte Java mỗi lần resort 512 quad sau warm-up trên JDK 21. Trên cùng runner, `quadScratchBaselineCheck` chạy bộ dữ liệu đó trong JVM riêng với đúng lớp `QuadSorter` lấy từ commit `afe5442`. Mảng tạm của đường cũ ở kích thước này có ít nhất 6.144 byte payload mỗi lần. Đây là phép đo lượng cấp phát trong harness. Các số liệu RAM hoặc FPS của Minecraft, GPU, CPU và độ ổn định trên Android vẫn chưa được đo trong đợt này.
