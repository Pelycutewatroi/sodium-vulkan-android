# ARCHITECTURE — Sodium-Vulkan trên VulkanMod Android (MC 1.21.11)

Chi tiết phân tích nằm ở ARCHITECTURE_AUDIT.md. File này ghi quyết định thiết kế đang áp dụng và trạng thái hiện tại.

## Quyết định

- Giữ chunk management của VulkanMod (WorldRenderer, SectionGrid, RenderSection, DrawBuffers, UploadManager).
- Chỉ port từ Sodium phần CPU meshing không phụ thuộc OpenGL: compile/, translucent_sorting/, occlusion/, tree/, lists/.
- Không dùng ChunkRenderer, ShaderChunkRenderer, DefaultChunkRenderer, RenderRegionManager của Sodium.

## Vertex format

Sodium CompactChunkVertex (20 byte) được chuyển sang COMPRESSED_TERRAIN của VulkanMod (16 byte). Thuật toán nằm trong `net.vulkanmod.render.chunk.build.sodium`.

| Trường | Sodium (20 B) | VulkanMod (16 B) | Cách chuyển |
|---|---|---|---|
| Position | 20 bit mỗi trục, phủ local [-8, 24] | int16, value = (local - 4) * 2048 | pos20 / 16 - 24576, bão hòa ngoài dải int16 |
| Light | block bit 0-7, sky bit 8-15 | short, cùng bố cục | copy 16 bit thấp |
| UV | 15 bit + sign bit | ushort, texcoord = value / 32768 | bỏ sign bit |
| Color | 4 byte unorm | int | copy nguyên |
| Material, section | bit 16-31 | không có | bỏ (shader VulkanMod không đọc) |

## Giới hạn đã biết

- Position bão hòa khi local > 20 block. Vị trí trong section nằm ở [0, 16], nên không ảnh hưởng thực tế, nhưng cần kiểm tra với block model lệch lớn.
- Material bit bị bỏ. Nếu shader terrain của Sodium dùng material để điều chỉnh alpha hoặc ánh sáng, phần đó sẽ mất khi chuyển sang VulkanMod.
- UV bỏ epsilon theo sign của Sodium. Giá trị đã chứa bias 1/32768 vào trong, nên độ lệch tối đa là 1 đơn vị texture.

## Kiểm chứng

- `tools/vertex-harness/run.sh` so sánh SodiumVertexMath với bản replica của encoder Sodium: round trip 20 bit, sai số position ≤ 2 đơn vị, nibble light đúng, UV sai số ≤ 1.5 đơn vị. Kết quả: ALL CHECKS PASSED.
- Build Gradle đầy đủ chạy trên GitHub Actions (xem trạng thái run).
- Chưa kiểm chứng runtime. Chưa có thiết bị Android Vulkan.

## Việc còn lại

1. Chuyển shader terrain của Sodium sang SPIR-V, dùng SpirvCompiler của VulkanMod.
2. Port CPU meshing (compile/, translucent_sorting/, occlusion/) và nối `BuiltSectionMeshParts` vào UploadBuffer của VulkanMod, kèm contract giải phóng NativeBuffer.
3. Giải quyết 30 class mixin trùng, bắt đầu từ LevelRenderer và RenderSystem.
4. Kiểm tra trên thiết bị khi có sẵn.
