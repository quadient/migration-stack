package com.quadient.migration.example.docx.parser

import com.quadient.migration.api.Migration
import com.quadient.migration.api.dto.migrationmodel.builder.ImageBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphBuilder
import com.quadient.migration.shared.ImageOptions
import com.quadient.migration.shared.ImageType
import com.quadient.migration.shared.Size
import groovy.transform.Field
import org.apache.poi.common.usermodel.PictureType
import org.apache.poi.xwpf.usermodel.XWPFPicture
import org.apache.poi.xwpf.usermodel.XWPFPictureData
import org.apache.poi.xwpf.usermodel.XWPFRun
import com.quadient.migration.shared.TranslationIssue
import org.apache.xmlbeans.XmlObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.slf4j.Logger
import org.slf4j.LoggerFactory

@Field static Logger log = LoggerFactory.getLogger(this.class.name)

@Field
static Map<Long, String> imageIdByChecksum = [:]
@Field
static int imageCounter = 0

static void resetImageState() {
    imageIdByChecksum = [:]
    imageCounter = 0
}

static boolean hasRunImages(XWPFRun run) {
    return !run.embeddedPictures.isEmpty() || DocxVmlImages.hasImages(run)
}

static void processRunImages(Migration migration, XWPFRun run, String fileName, List<ParagraphBuilder.TextBuilder> textBuilders, Set<String> excludedEmbedIds = Collections.emptySet()) {
    run.getEmbeddedPictures().each { XWPFPicture picture ->
        XWPFPictureData data = picture.getPictureData()
        if (data == null) {
            return
        }
        String embedId = picture.getCTPicture()?.getBlipFill()?.getBlip()?.getEmbed()
        if (embedId && excludedEmbedIds.contains(embedId)) {
            return
        }
        String imageId = registerImageData(migration, data, fileName, resolveOptions(picture))
        recordPictureIssues(migration, imageId, picture.CTPicture)
        addImageRef(textBuilders, imageId)
    }

    DocxVmlImages.extract(run).each { VmlImageSource source ->
        String imageId
        if (source.embedId) {
            if (excludedEmbedIds.contains(source.embedId)) {
                return
            }
            XWPFPictureData data = run.document.getPictureDataByID(source.embedId)
            imageId = data == null ? null : registerImageData(migration, data, fileName, source.options)
        } else {
            imageId = registerImageBytes(migration, source.bytes, fileName, source.imageType, source.options, source.checksum)
        }
        addImageRef(textBuilders, imageId)
    }
}

private static void addImageRef(List<ParagraphBuilder.TextBuilder> textBuilders, String imageId) {
    if (imageId != null) {
        textBuilders.add(new ParagraphBuilder.TextBuilder().imageRef(imageId))
    }
}

static String registerImageData(Migration migration, XWPFPictureData data, String fileName, ImageOptions options) {
    Long checksum = data.getChecksum()
    if (checksum != null && imageIdByChecksum.containsKey(checksum)) {
        return imageIdByChecksum[checksum]
    }
    ImageType imageType = toImageType(data.getPictureTypeEnum())
    if (imageType == ImageType.Unknown) {
        log.warn "  Warning: Skipping embedded image with unsupported type: ${data.getPictureTypeEnum()}"
        return null
    }
    return registerImageBytes(migration, data.getData(), fileName, imageType, options, checksum)
}

private static String registerImageBytes(Migration migration, byte[] imageBytes, String fileName, ImageType imageType,
                                         ImageOptions options, Long checksum) {
    if (checksum != null && imageIdByChecksum.containsKey(checksum)) {
        return imageIdByChecksum[checksum]
    }

    String imageId = "${fileName}_img_${++imageCounter}"
    String storagePath = "${imageId}${imageType.extension()}"

    // Storage has both String and byte[] overloads. Keep the declared type so a malformed/empty picture payload
    // cannot make Groovy select neither overload at runtime.
    migration.storage.write(storagePath, imageBytes)

    def imageBuilder = new ImageBuilder(imageId)
            .sourcePath(storagePath)
            .imageType(imageType)
            .originLocations([fileName])

    if (options) {
        imageBuilder.options(options)
    }

    migration.imageRepository.upsert(imageBuilder.build())

    if (checksum != null) {
        imageIdByChecksum[checksum] = imageId
    }
    return imageId
}

// Crop and picture effects belong to a placement, while the image is shared by all placements of the same data, and
// the model has neither. Each is recorded on the image so the review sees that a placement differs from the file.
static void recordPictureIssues(Migration migration, String imageId, XmlObject placement) {
    if (imageId == null || placement == null) {
        return
    }
    List<TranslationIssue> issues = []
    List<Element> elements = drawingElements(placement.domNode)

    Element crop = elements.find { it.localName == "srcRect" }
    Map<String, String> edges = [l: "left", t: "top", r: "right", b: "bottom"]
            .findAll { attribute, side -> (crop?.getAttribute(attribute) ?: "0") != "0" }
    if (edges) {
        String description = edges.collect { attribute, side ->
            String.format(Locale.ROOT, "%s %.1f%%", side, (crop.getAttribute(attribute) as double) / 1000d)
        }.join(", ")
        String data = edges.keySet().collect { "${it}=\"${crop.getAttribute(it)}\"" }.join(" ")
        issues.add(new TranslationIssue("docx:image:crop", "Image is shown cropped (${description}); the model uses the whole image", data))
    }

    List<String> effects = elements.findAll { it.localName == "blip" }.collectMany { Element blip ->
        childElements(blip).findAll { it.localName != "extLst" }*.localName
    } + elements.findAll { it.localName == "imgEffect" }.collectMany { childElements(it)*.localName }
    if (effects) {
        issues.add(new TranslationIssue("docx:image:effect", "Picture effects are not translated: ${effects.join(', ')}", effects.join(" ")))
    }

    if (issues) {
        def image = migration.imageRepository.find(imageId)
        List<TranslationIssue> added = issues.findAll { !image.translationIssues.contains(it) }
        if (added) {
            image.translationIssues = image.translationIssues + added
            migration.imageRepository.upsert(image)
            added.each { log.warn "  Warning: ${it.message} ('${imageId}')" }
        }
    }
}

private static List<Element> drawingElements(Node node) {
    List<Element> result = []
    childElements(node).each { Element child ->
        result.add(child)
        result.addAll(drawingElements(child))
    }
    return result
}

private static List<Element> childElements(Node node) {
    def children = node.childNodes
    return (0..<children.length).collect { children.item(it) }.findAll { it instanceof Element } as List<Element>
}

private static ImageOptions resolveOptions(XWPFPicture picture) {
    try {
        double widthPt = picture.getWidth()
        double heightPt = picture.getDepth()
        if (widthPt > 0 && heightPt > 0) {
            return new ImageOptions(Size.ofPoints(widthPt), Size.ofPoints(heightPt))
        }
    } catch (Exception ignored) {
        // Picture is missing shape xfrm/ext data - skip sizing rather than fail the whole run.
    }
    return null
}

private static ImageType toImageType(PictureType pictureType) {
    switch (pictureType) {
        case PictureType.PNG:
            return ImageType.Png
        case PictureType.JPEG:
        case PictureType.CMYKJPEG:
            return ImageType.Jpeg
        case PictureType.GIF:
            return ImageType.Gif
        case PictureType.BMP:
        case PictureType.DIB:
            return ImageType.Bmp
        case PictureType.TIFF:
            return ImageType.Tiff
        case PictureType.SVG:
            return ImageType.Svg
        default:
            return ImageType.Unknown
    }
}
