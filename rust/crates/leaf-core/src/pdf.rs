//! Reading inside PDF files: the pictures they embed and where their text sits.
//!
//! Page rendering stays with the platform renderer; this module reads the file structure (through
//! `lopdf`) for two things a renderer doesn't give: the original image streams, and text runs with
//! page positions, from which the app rebuilds tables.

use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex};

use lopdf::content::Content;
use lopdf::Encoding;
use lopdf::{Dictionary, Document, Object, ObjectId, Stream};

/// Largest picture we decode, in pixels (about 64 megapixels).
const MAX_PIXELS: u64 = 64_000_000;
/// Decompressed size cap for a single content or image stream.
const MAX_STREAM: usize = 512 * 1024 * 1024;
/// How deep form XObjects may nest before we stop following them.
const MAX_DEPTH: u32 = 8;

#[derive(Debug, uniffi::Error)]
pub enum PdfError {
    /// The file isn't a PDF we can read.
    Damaged { detail: String },
    /// The PDF needs a password to open.
    Password,
    /// The page number is outside the document.
    NoSuchPage,
}

impl std::fmt::Display for PdfError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            PdfError::Damaged { detail } => write!(f, "damaged PDF: {detail}"),
            PdfError::Password => write!(f, "the PDF is password protected"),
            PdfError::NoSuchPage => write!(f, "no such page"),
        }
    }
}

impl std::error::Error for PdfError {}

fn damaged(e: impl std::fmt::Display) -> PdfError {
    PdfError::Damaged { detail: e.to_string() }
}

#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ImageFormat {
    /// The original JPEG bytes, unchanged.
    Jpeg,
    /// Decoded pixels written as PNG (with transparency when the PDF has a soft mask).
    Png,
    /// The original JPEG 2000 bytes, unchanged.
    Jpeg2000,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct PdfImage {
    pub width: u32,
    pub height: u32,
    pub format: ImageFormat,
    pub data: Vec<u8>,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct PageImages {
    pub images: Vec<PdfImage>,
    /// Pictures found but stored in a way we can't convert (fax, JBIG2, unusual colour spaces).
    pub skipped: u32,
}

/// A piece of text drawn in one go, in page points with the origin at the top left of the page as
/// displayed (rotation applied).
#[derive(uniffi::Record, Debug, Clone, PartialEq)]
pub struct TextRun {
    pub x: f32,
    /// Baseline.
    pub y: f32,
    pub width: f32,
    /// Font size on the page, in points.
    pub size: f32,
    pub text: String,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct PageText {
    pub width: f32,
    pub height: f32,
    pub runs: Vec<TextRun>,
}

/// An open PDF. Parsing happens once in [PdfDoc::open]; page calls are cheap to repeat.
#[derive(uniffi::Object)]
pub struct PdfDoc {
    doc: Mutex<Document>,
    pages: Vec<ObjectId>,
}

#[uniffi::export]
impl PdfDoc {
    /// Opens the PDF at [path]. Files encrypted with an empty user password (common for
    /// "no printing" restrictions) open normally.
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Arc<Self>, PdfError> {
        Self::open_with_password(path, String::new())
    }

    /// Opens a password-protected PDF at [path] in memory without modifying the file.
    #[uniffi::constructor]
    pub fn open_with_password(path: String, password: String) -> Result<Arc<Self>, PdfError> {
        let bytes = std::fs::read(&path).map_err(damaged)?;
        Self::from_bytes_with_password(&bytes, &password).map(Arc::new)
    }

    pub fn page_count(&self) -> u32 {
        self.pages.len() as u32
    }

    /// Pictures on page [page] (0-based), each once, ignoring ones smaller than [min_side] pixels.
    pub fn page_images(&self, page: u32, min_side: u32) -> Result<PageImages, PdfError> {
        let doc = self.doc.lock().map_err(damaged)?;
        let page_id = *self.pages.get(page as usize).ok_or(PdfError::NoSuchPage)?;
        let mut out = PageImages { images: Vec::new(), skipped: 0 };
        let mut seen = HashSet::new();
        let (own, inherited) = doc.get_page_resources(page_id).map_err(damaged)?;
        let mut dicts: Vec<&Dictionary> = own.into_iter().collect();
        dicts.extend(inherited.iter().filter_map(|id| doc.get_dictionary(*id).ok()));
        for res in dicts {
            collect_images(&doc, res, &mut seen, min_side, &mut out, 0);
        }
        Ok(out)
    }

    /// Text runs on page [page] (0-based), in drawing order.
    pub fn page_text(&self, page: u32) -> Result<PageText, PdfError> {
        let doc = self.doc.lock().map_err(damaged)?;
        let page_id = *self.pages.get(page as usize).ok_or(PdfError::NoSuchPage)?;
        page_text(&doc, page_id)
    }
}

impl PdfDoc {
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, PdfError> {
        Self::from_bytes_with_password(bytes, "")
    }

    pub fn from_bytes_with_password(bytes: &[u8], password: &str) -> Result<Self, PdfError> {
        let mut doc = Document::load_mem(bytes).map_err(|e| match e {
            lopdf::Error::Decryption(_) | lopdf::Error::InvalidPassword => PdfError::Password,
            other => damaged(other),
        })?;
        if doc.is_encrypted() && doc.decrypt(password).is_err() {
            return Err(PdfError::Password);
        }
        let pages = doc.get_pages().into_values().collect();
        Ok(Self { doc: Mutex::new(doc), pages })
    }
}

// ---------------------------------------------------------------------------------------------
// Images
// ---------------------------------------------------------------------------------------------

fn collect_images(
    doc: &Document,
    resources: &Dictionary,
    seen: &mut HashSet<ObjectId>,
    min_side: u32,
    out: &mut PageImages,
    depth: u32,
) {
    let Ok(xobjects) = resources.get_deref(b"XObject", doc).and_then(Object::as_dict) else { return };
    for (_, obj) in xobjects.iter() {
        let Ok(id) = obj.as_reference() else { continue };
        if !seen.insert(id) {
            continue;
        }
        let Ok(stream) = doc.get_object(id).and_then(Object::as_stream) else { continue };
        match stream.dict.get(b"Subtype").and_then(Object::as_name) {
            Ok(b"Image") => match convert_image(doc, stream) {
                Some(img) if img.width >= min_side && img.height >= min_side => out.images.push(img),
                Some(_) => {}
                None => out.skipped += 1,
            },
            Ok(b"Form") if depth < MAX_DEPTH => {
                if let Ok(res) = stream.dict.get_deref(b"Resources", doc).and_then(Object::as_dict) {
                    collect_images(doc, res, seen, min_side, out, depth + 1);
                }
            }
            _ => {}
        }
    }
}

fn int(dict: &Dictionary, key: &[u8], doc: &Document) -> Option<i64> {
    dict.get_deref(key, doc).ok().and_then(|o| o.as_i64().ok())
}

/// Colour space of an image, reduced to what we can turn into pixels.
enum Space {
    Gray,
    Rgb,
    Cmyk,
    /// Palette entries already converted to RGB.
    Indexed(Vec<[u8; 3]>),
}

fn color_space(doc: &Document, obj: &Object, depth: u32) -> Option<Space> {
    if depth > 4 {
        return None;
    }
    let obj = doc.dereference(obj).ok()?.1;
    match obj {
        Object::Name(n) => match n.as_slice() {
            b"DeviceGray" | b"CalGray" | b"G" => Some(Space::Gray),
            b"DeviceRGB" | b"CalRGB" | b"RGB" => Some(Space::Rgb),
            b"DeviceCMYK" | b"CMYK" => Some(Space::Cmyk),
            _ => None,
        },
        Object::Array(a) => {
            let kind = a.first()?.as_name().ok()?;
            match kind {
                b"ICCBased" => {
                    let s = doc.dereference(a.get(1)?).ok()?.1.as_stream().ok()?;
                    match int(&s.dict, b"N", doc).unwrap_or(3) {
                        1 => Some(Space::Gray),
                        4 => Some(Space::Cmyk),
                        _ => Some(Space::Rgb),
                    }
                }
                b"CalRGB" | b"Lab" => Some(Space::Rgb),
                b"CalGray" => Some(Space::Gray),
                b"Indexed" | b"I" => {
                    let base = color_space(doc, a.get(1)?, depth + 1)?;
                    let hival = a.get(2)?.as_i64().ok()?.clamp(0, 255) as usize;
                    let lookup: Vec<u8> = match doc.dereference(a.get(3)?).ok()?.1 {
                        Object::String(s, _) => s.clone(),
                        Object::Stream(s) => s.decompressed_content().unwrap_or_else(|_| s.content.clone()),
                        _ => return None,
                    };
                    let comps = match base {
                        Space::Gray => 1,
                        Space::Rgb => 3,
                        Space::Cmyk => 4,
                        Space::Indexed(_) => return None,
                    };
                    let palette = (0..=hival)
                        .map(|i| {
                            let at = |k: usize| lookup.get(i * comps + k).copied().unwrap_or(0);
                            match comps {
                                1 => [at(0); 3],
                                3 => [at(0), at(1), at(2)],
                                _ => cmyk_to_rgb(at(0), at(1), at(2), at(3)),
                            }
                        })
                        .collect();
                    Some(Space::Indexed(palette))
                }
                _ => None,
            }
        }
        _ => None,
    }
}

fn cmyk_to_rgb(c: u8, m: u8, y: u8, k: u8) -> [u8; 3] {
    let f = |v: u8| ((255 - v as u32) * (255 - k as u32) / 255) as u8;
    [f(c), f(m), f(y)]
}

fn convert_image(doc: &Document, stream: &Stream) -> Option<PdfImage> {
    let dict = &stream.dict;
    let width = int(dict, b"Width", doc)?.max(0) as u32;
    let height = int(dict, b"Height", doc)?.max(0) as u32;
    if width == 0 || height == 0 || (width as u64) * (height as u64) > MAX_PIXELS {
        return None;
    }
    let filters: Vec<Vec<u8>> = stream.filters().map(|f| f.into_iter().map(<[u8]>::to_vec).collect()).unwrap_or_default();
    let last = filters.last().map(Vec::as_slice);
    match last {
        Some(b"DCTDecode") | Some(b"DCT") if filters.len() == 1 => {
            return Some(PdfImage { width, height, format: ImageFormat::Jpeg, data: stream.content.clone() });
        }
        Some(b"JPXDecode") if filters.len() == 1 => {
            return Some(PdfImage { width, height, format: ImageFormat::Jpeg2000, data: stream.content.clone() });
        }
        Some(b"DCTDecode") | Some(b"DCT") | Some(b"JPXDecode") | Some(b"CCITTFaxDecode") | Some(b"CCF")
        | Some(b"JBIG2Decode") => return None,
        _ => {}
    }
    if dict.get(b"ImageMask").and_then(Object::as_bool).unwrap_or(false) {
        return None;
    }
    let bpc = int(dict, b"BitsPerComponent", doc).unwrap_or(8) as u32;
    let space = color_space(doc, dict.get(b"ColorSpace").ok()?, 0)?;
    let comps: u32 = match space {
        Space::Gray | Space::Indexed(_) => 1,
        Space::Rgb => 3,
        Space::Cmyk => 4,
    };
    if !matches!(bpc, 1 | 2 | 4 | 8 | 16) || (bpc < 8 && comps > 1) {
        return None;
    }
    let row_bytes = ((width * comps * bpc + 7) / 8) as usize;
    let need = row_bytes * height as usize;
    let raw = if filters.is_empty() {
        stream.content.clone()
    } else {
        stream.decompressed_content_with_limit(need + 4096).ok()?
    };
    if raw.len() < need {
        return None;
    }
    // Inverted 1-component images (/Decode [1 0]), common for scans stored as 1-bit gray.
    let invert = matches!(space, Space::Gray)
        && dict
            .get(b"Decode")
            .and_then(Object::as_array)
            .ok()
            .and_then(|a| a.first())
            .and_then(|o| o.as_float().ok())
            .is_some_and(|v| v > 0.5);

    let sample = |row: &[u8], x: usize, c: usize| -> u8 {
        let i = x * comps as usize + c;
        match bpc {
            8 => row[i],
            16 => row[i * 2],
            _ => {
                let bit = i * bpc as usize;
                let byte = row[bit / 8];
                let shift = 8 - bpc as usize - (bit % 8);
                let v = (byte >> shift) & ((1u8 << bpc) - 1);
                v
            }
        }
    };
    let scale_bits = |v: u8| -> u8 {
        match bpc {
            1 => v * 255,
            2 => v * 85,
            4 => v * 17,
            _ => v,
        }
    };

    let alpha = soft_mask(doc, dict, width, height);
    let gray_out = matches!(space, Space::Gray);
    let channels = if gray_out { 1 } else { 3 } + if alpha.is_some() { 1 } else { 0 };
    let mut pixels = Vec::with_capacity(width as usize * height as usize * channels);
    for y in 0..height as usize {
        let row = &raw[y * row_bytes..(y + 1) * row_bytes];
        for x in 0..width as usize {
            match &space {
                Space::Gray => {
                    let v = scale_bits(sample(row, x, 0));
                    pixels.push(if invert { 255 - v } else { v });
                }
                Space::Rgb => (0..3).for_each(|c| pixels.push(sample(row, x, c))),
                Space::Cmyk => {
                    let rgb = cmyk_to_rgb(sample(row, x, 0), sample(row, x, 1), sample(row, x, 2), sample(row, x, 3));
                    pixels.extend_from_slice(&rgb);
                }
                Space::Indexed(p) => {
                    let i = sample(row, x, 0) as usize;
                    pixels.extend_from_slice(p.get(i).unwrap_or(&[0, 0, 0]));
                }
            }
            if let Some(a) = &alpha {
                pixels.push(a[y * width as usize + x]);
            }
        }
    }
    let color = match (gray_out, alpha.is_some()) {
        (true, false) => png::ColorType::Grayscale,
        (true, true) => png::ColorType::GrayscaleAlpha,
        (false, false) => png::ColorType::Rgb,
        (false, true) => png::ColorType::Rgba,
    };
    let data = encode_png(width, height, color, &pixels)?;
    Some(PdfImage { width, height, format: ImageFormat::Png, data })
}

/// An 8-bit gray soft mask of the same size, as per-pixel alpha.
fn soft_mask(doc: &Document, dict: &Dictionary, width: u32, height: u32) -> Option<Vec<u8>> {
    let mask = dict.get_deref(b"SMask", doc).ok()?.as_stream().ok()?;
    if int(&mask.dict, b"Width", doc)? as u32 != width
        || int(&mask.dict, b"Height", doc)? as u32 != height
        || int(&mask.dict, b"BitsPerComponent", doc).unwrap_or(8) != 8
    {
        return None;
    }
    let n = width as usize * height as usize;
    let data = if mask.filters().map(|f| f.is_empty()).unwrap_or(true) {
        mask.content.clone()
    } else {
        mask.decompressed_content_with_limit(n + 4096).ok()?
    };
    (data.len() >= n).then(|| data[..n].to_vec())
}

fn encode_png(width: u32, height: u32, color: png::ColorType, pixels: &[u8]) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    {
        let mut enc = png::Encoder::new(&mut out, width, height);
        enc.set_color(color);
        enc.set_depth(png::BitDepth::Eight);
        enc.set_compression(png::Compression::Fast);
        let mut writer = enc.write_header().ok()?;
        writer.write_image_data(pixels).ok()?;
    }
    Some(out)
}

// ---------------------------------------------------------------------------------------------
// Text
// ---------------------------------------------------------------------------------------------

/// A PDF matrix [a b c d e f]: x' = a*x + c*y + e, y' = b*x + d*y + f.
#[derive(Clone, Copy, Debug)]
struct M([f32; 6]);

impl M {
    const ID: M = M([1.0, 0.0, 0.0, 1.0, 0.0, 0.0]);

    /// self then other (PDF's "self × other").
    fn then(self, o: M) -> M {
        let [a, b, c, d, e, f] = self.0;
        let [a2, b2, c2, d2, e2, f2] = o.0;
        M([
            a * a2 + b * c2,
            a * b2 + b * d2,
            c * a2 + d * c2,
            c * b2 + d * d2,
            e * a2 + f * c2 + e2,
            e * b2 + f * d2 + f2,
        ])
    }

    fn apply(self, x: f32, y: f32) -> (f32, f32) {
        let [a, b, c, d, e, f] = self.0;
        (a * x + c * y + e, b * x + d * y + f)
    }

    fn translate(x: f32, y: f32) -> M {
        M([1.0, 0.0, 0.0, 1.0, x, y])
    }
}

fn nums(ops: &[Object]) -> Vec<f32> {
    ops.iter().filter_map(|o| o.as_float().ok()).collect()
}

fn matrix(ops: &[Object]) -> Option<M> {
    let n = nums(ops);
    (n.len() == 6).then(|| M([n[0], n[1], n[2], n[3], n[4], n[5]]))
}

struct Font<'a> {
    encoding: Option<Encoding<'a>>,
    /// Character codes are two bytes (Type0 fonts with Identity or UCS2 CMaps).
    two_byte: bool,
    /// Widths in thousandths of an em, by character code.
    widths: HashMap<u32, f32>,
    default_width: f32,
}

impl<'a> Font<'a> {
    fn load(doc: &'a Document, dict: &'a Dictionary) -> Font<'a> {
        let encoding = dict.get_font_encoding_with_limit(doc, 16 * 1024 * 1024).ok();
        let subtype = dict.get(b"Subtype").and_then(Object::as_name).unwrap_or(b"");
        let mut widths = HashMap::new();
        if subtype == b"Type0" {
            let mut default_width = 1000.0;
            if let Some(desc) = dict
                .get_deref(b"DescendantFonts", doc)
                .and_then(Object::as_array)
                .ok()
                .and_then(|a| a.first())
                .and_then(|o| doc.dereference(o).ok())
                .and_then(|(_, o)| o.as_dict().ok())
            {
                if let Some(dw) = desc.get_deref(b"DW", doc).ok().and_then(|o| o.as_float().ok()) {
                    default_width = dw;
                }
                if let Ok(w) = desc.get_deref(b"W", doc).and_then(Object::as_array) {
                    let mut i = 0;
                    while i < w.len() {
                        let first = doc.dereference(&w[i]).ok().and_then(|(_, o)| o.as_i64().ok());
                        let next = w.get(i + 1).and_then(|o| doc.dereference(o).ok()).map(|(_, o)| o);
                        match (first, next) {
                            (Some(c), Some(Object::Array(list))) => {
                                for (k, v) in list.iter().enumerate() {
                                    if let Ok(v) = v.as_float() {
                                        widths.insert(c as u32 + k as u32, v);
                                    }
                                }
                                i += 2;
                            }
                            (Some(c0), Some(o)) if o.as_i64().is_ok() => {
                                let c1 = o.as_i64().unwrap_or(c0);
                                let v = w.get(i + 2).and_then(|o| o.as_float().ok()).unwrap_or(default_width);
                                for c in c0..=c1.min(c0 + 65_535) {
                                    widths.insert(c as u32, v);
                                }
                                i += 3;
                            }
                            _ => break,
                        }
                    }
                }
            }
            return Font { encoding, two_byte: true, widths, default_width };
        }
        let first = int(dict, b"FirstChar", doc).unwrap_or(0).max(0) as u32;
        if let Ok(w) = dict.get_deref(b"Widths", doc).and_then(Object::as_array) {
            for (k, v) in w.iter().enumerate() {
                if let Some(v) = doc.dereference(v).ok().and_then(|(_, o)| o.as_float().ok()) {
                    widths.insert(first + k as u32, v);
                }
            }
        }
        // Type3 widths are in glyph space; scale them to thousandths of an em.
        if subtype == b"Type3" {
            if let Some(scale) = dict
                .get_deref(b"FontMatrix", doc)
                .ok()
                .and_then(|o| o.as_array().ok())
                .and_then(|a| a.first())
                .and_then(|o| o.as_float().ok())
            {
                widths.values_mut().for_each(|w| *w *= scale * 1000.0);
            }
        }
        // Standard 14 fonts without /Widths: a typical average glyph width.
        Font { encoding, two_byte: false, widths, default_width: 500.0 }
    }

    /// Text and per-code widths (thousandths of an em) and whether each code is a single-byte space.
    fn decode(&self, bytes: &[u8]) -> (String, Vec<(f32, bool)>) {
        let text = match &self.encoding {
            Some(e) => e.bytes_to_string(bytes).unwrap_or_default(),
            None => bytes.iter().map(|&b| b as char).collect(),
        };
        let codes: Vec<(f32, bool)> = if self.two_byte {
            bytes
                .chunks(2)
                .map(|c| {
                    let code = if c.len() == 2 { (c[0] as u32) << 8 | c[1] as u32 } else { c[0] as u32 };
                    (*self.widths.get(&code).unwrap_or(&self.default_width), false)
                })
                .collect()
        } else {
            bytes
                .iter()
                .map(|&b| (*self.widths.get(&(b as u32)).unwrap_or(&self.default_width), b == 32))
                .collect()
        };
        (text, codes)
    }
}

#[derive(Clone)]
struct TextState {
    ctm: M,
    char_spacing: f32,
    word_spacing: f32,
    h_scale: f32,
    leading: f32,
    font: Option<Vec<u8>>,
    size: f32,
}

struct Walker<'a> {
    doc: &'a Document,
    /// Converts user space to display space (top-left origin, rotation applied).
    to_display: M,
    runs: Vec<TextRun>,
    fonts: HashMap<ObjectId, Font<'a>>,
    inline_fonts: HashMap<*const Dictionary, Font<'a>>,
}

fn page_box(doc: &Document, page_id: ObjectId) -> [f32; 4] {
    // CropBox (or MediaBox) may be inherited from the page tree.
    let mut node = doc.get_dictionary(page_id).ok();
    let mut depth = 0;
    while let Some(d) = node {
        for key in [b"CropBox".as_slice(), b"MediaBox".as_slice()] {
            if let Ok(a) = d.get_deref(key, doc).and_then(Object::as_array) {
                let n: Vec<f32> = a.iter().filter_map(|o| doc.dereference(o).ok()?.1.as_float().ok()).collect();
                if n.len() == 4 {
                    return [n[0].min(n[2]), n[1].min(n[3]), n[0].max(n[2]), n[1].max(n[3])];
                }
            }
        }
        node = d.get(b"Parent").and_then(Object::as_reference).ok().and_then(|id| doc.get_dictionary(id).ok());
        depth += 1;
        if depth > 32 {
            break;
        }
    }
    [0.0, 0.0, 612.0, 792.0]
}

fn page_rotation(doc: &Document, page_id: ObjectId) -> i64 {
    let mut node = doc.get_dictionary(page_id).ok();
    let mut depth = 0;
    while let Some(d) = node {
        if let Ok(r) = d.get_deref(b"Rotate", doc).and_then(|o| o.as_i64()) {
            return r.rem_euclid(360);
        }
        node = d.get(b"Parent").and_then(Object::as_reference).ok().and_then(|id| doc.get_dictionary(id).ok());
        depth += 1;
        if depth > 32 {
            break;
        }
    }
    0
}

fn page_text(doc: &Document, page_id: ObjectId) -> Result<PageText, PdfError> {
    let [x0, y0, x1, y1] = page_box(doc, page_id);
    let (w, h) = (x1 - x0, y1 - y0);
    // User space → top-left origin → rotated as displayed.
    let flip = M([1.0, 0.0, 0.0, -1.0, -x0, y1]);
    let (to_display, width, height) = match page_rotation(doc, page_id) {
        90 => (flip.then(M([0.0, 1.0, -1.0, 0.0, h, 0.0])), h, w),
        180 => (flip.then(M([-1.0, 0.0, 0.0, -1.0, w, h])), w, h),
        270 => (flip.then(M([0.0, -1.0, 1.0, 0.0, 0.0, w])), h, w),
        _ => (flip, w, h),
    };
    let mut walker = Walker { doc, to_display, runs: Vec::new(), fonts: HashMap::new(), inline_fonts: HashMap::new() };

    let content = doc.get_page_content_with_limit(page_id, MAX_STREAM).map_err(damaged)?;
    let (own, inherited) = doc.get_page_resources(page_id).map_err(damaged)?;
    let mut res: Vec<&Dictionary> = own.into_iter().collect();
    res.extend(inherited.iter().filter_map(|id| doc.get_dictionary(*id).ok()));
    walker.walk(&content, &res, M::ID, 0);
    Ok(PageText { width, height, runs: walker.runs })
}

impl<'a> Walker<'a> {
    fn lookup(&self, res: &[&'a Dictionary], kind: &[u8], name: &[u8]) -> Option<(Option<ObjectId>, &'a Object)> {
        res.iter().find_map(|r| {
            let dict = r.get_deref(kind, self.doc).ok()?.as_dict().ok()?;
            let obj = dict.get(name).ok()?;
            self.doc.dereference(obj).ok()
        })
    }

    fn font(&mut self, res: &[&'a Dictionary], name: &[u8]) -> Option<&Font<'a>> {
        let (id, obj) = self.lookup(res, b"Font", name)?;
        let dict = obj.as_dict().ok()?;
        match id {
            Some(id) => Some(self.fonts.entry(id).or_insert_with(|| Font::load(self.doc, dict))),
            None => Some(
                self.inline_fonts.entry(dict as *const Dictionary).or_insert_with(|| Font::load(self.doc, dict)),
            ),
        }
    }

    fn walk(&mut self, data: &[u8], res: &[&'a Dictionary], ctm: M, depth: u32) {
        let Ok(content) = Content::decode(data) else { return };
        let mut stack: Vec<TextState> = Vec::new();
        let mut st = TextState {
            ctm,
            char_spacing: 0.0,
            word_spacing: 0.0,
            h_scale: 1.0,
            leading: 0.0,
            font: None,
            size: 0.0,
        };
        let mut tm = M::ID;
        let mut tlm = M::ID;
        for op in &content.operations {
            let o = &op.operands;
            match op.operator.as_str() {
                "q" => stack.push(st.clone()),
                "Q" => {
                    if let Some(s) = stack.pop() {
                        st = s;
                    }
                }
                "cm" => {
                    if let Some(m) = matrix(o) {
                        st.ctm = m.then(st.ctm);
                    }
                }
                "BT" => {
                    tm = M::ID;
                    tlm = M::ID;
                }
                "Tf" => {
                    st.font = o.first().and_then(|f| f.as_name().ok()).map(<[u8]>::to_vec);
                    st.size = o.get(1).and_then(|s| s.as_float().ok()).unwrap_or(0.0);
                }
                "Tc" => st.char_spacing = nums(o).first().copied().unwrap_or(0.0),
                "Tw" => st.word_spacing = nums(o).first().copied().unwrap_or(0.0),
                "Tz" => st.h_scale = nums(o).first().copied().unwrap_or(100.0) / 100.0,
                "TL" => st.leading = nums(o).first().copied().unwrap_or(0.0),
                "Td" | "TD" => {
                    let n = nums(o);
                    if n.len() == 2 {
                        if op.operator == "TD" {
                            st.leading = -n[1];
                        }
                        tlm = M::translate(n[0], n[1]).then(tlm);
                        tm = tlm;
                    }
                }
                "Tm" => {
                    if let Some(m) = matrix(o) {
                        tlm = m;
                        tm = m;
                    }
                }
                "T*" => {
                    tlm = M::translate(0.0, -st.leading).then(tlm);
                    tm = tlm;
                }
                "Tj" | "'" | "\"" | "TJ" => {
                    if op.operator != "Tj" && op.operator != "TJ" {
                        tlm = M::translate(0.0, -st.leading).then(tlm);
                        tm = tlm;
                    }
                    if op.operator == "\"" {
                        let n = nums(o);
                        if n.len() >= 2 {
                            st.word_spacing = n[0];
                            st.char_spacing = n[1];
                        }
                    }
                    let parts: Vec<&Object> = match op.operator.as_str() {
                        "TJ" => o.first().and_then(|a| a.as_array().ok()).map(|a| a.iter().collect()).unwrap_or_default(),
                        "\"" => o.get(2).into_iter().collect(),
                        _ => o.first().into_iter().collect(),
                    };
                    tm = self.show(res, &st, tm, &parts);
                }
                "Do" if depth < MAX_DEPTH => {
                    let Some(name) = o.first().and_then(|n| n.as_name().ok()) else { continue };
                    let Some((_, obj)) = self.lookup(res, b"XObject", name) else { continue };
                    let Ok(stream) = obj.as_stream() else { continue };
                    if stream.dict.get(b"Subtype").and_then(Object::as_name).ok() != Some(b"Form".as_slice()) {
                        continue;
                    }
                    let form_m = stream.dict.get(b"Matrix").and_then(Object::as_array).ok().and_then(|a| matrix(a));
                    let form_ctm = form_m.unwrap_or(M::ID).then(st.ctm);
                    let mut form_res: Vec<&'a Dictionary> = Vec::new();
                    if let Ok(r) = stream.dict.get_deref(b"Resources", self.doc).and_then(Object::as_dict) {
                        form_res.push(r);
                    }
                    form_res.extend_from_slice(res);
                    let data = if stream.filters().map(|f| f.is_empty()).unwrap_or(true) {
                        stream.content.clone()
                    } else {
                        match stream.decompressed_content_with_limit(MAX_STREAM) {
                            Ok(d) => d,
                            Err(_) => continue,
                        }
                    };
                    self.walk(&data, &form_res, form_ctm, depth + 1);
                }
                _ => {}
            }
        }
    }

    /// Draws the strings in [parts] (with TJ spacing numbers) and returns the advanced text matrix.
    fn show(&mut self, res: &[&'a Dictionary], st: &TextState, mut tm: M, parts: &[&Object]) -> M {
        let Some(font_name) = st.font.clone() else { return tm };
        let size = st.size;
        let to_display = self.to_display;
        let ctm = st.ctm;
        let Some(font) = self.font(res, &font_name) else { return tm };

        let mut text = String::new();
        let mut start: Option<M> = None;
        let mut pending: Vec<TextRun> = Vec::new();
        let flush = |text: &mut String, start: &mut Option<M>, end: M, out: &mut Vec<TextRun>| {
            if let Some(s) = start.take() {
                if !text.trim().is_empty() {
                    let full_s = s.then(ctm).then(to_display);
                    let full_e = end.then(ctm).then(to_display);
                    let (sx, sy) = full_s.apply(0.0, 0.0);
                    let (ex, _) = full_e.apply(0.0, 0.0);
                    // Font size on the page: length of the text-space unit vertical, times size.
                    let [_, _, c, d, _, _] = s.then(ctm).0;
                    let eff = (c * c + d * d).sqrt() * size;
                    out.push(TextRun {
                        x: sx.min(ex),
                        y: sy,
                        width: (ex - sx).abs(),
                        size: eff.abs(),
                        text: std::mem::take(text),
                    });
                }
            }
            text.clear();
        };

        for part in parts {
            match part {
                Object::String(bytes, _) => {
                    let (s, codes) = font.decode(bytes);
                    if start.is_none() {
                        start = Some(tm);
                    }
                    text.push_str(&s);
                    let mut adv = 0.0;
                    for (w, is_space) in codes {
                        adv += (w / 1000.0 * size + st.char_spacing + if is_space { st.word_spacing } else { 0.0 })
                            * st.h_scale;
                    }
                    tm = M::translate(adv, 0.0).then(tm);
                }
                other => {
                    let Ok(n) = other.as_float() else { continue };
                    // Large gaps inside a TJ array separate table cells; moderate ones are spaces.
                    if -n > 1500.0 {
                        flush(&mut text, &mut start, tm, &mut pending);
                    } else if -n > 200.0 && !text.is_empty() && !text.ends_with(' ') {
                        text.push(' ');
                    }
                    tm = M::translate(-n / 1000.0 * size * st.h_scale, 0.0).then(tm);
                }
            }
        }
        flush(&mut text, &mut start, tm, &mut pending);
        self.runs.extend(pending);
        tm
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// A minimal one-page PDF with a 3-column table drawn with Helvetica and one 2×2 RGB picture.
    pub(crate) fn sample_pdf() -> Vec<u8> {
        use lopdf::dictionary;
        let mut doc = Document::with_version("1.5");
        let pages_id = doc.new_object_id();
        let font_id = doc.add_object(dictionary! {
            "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica",
            "FirstChar" => 32, "Widths" => (32..127).map(|_| Object::Integer(500)).collect::<Vec<_>>(),
        });
        let img = Stream::new(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Image", "Width" => 2, "Height" => 2,
                "ColorSpace" => "DeviceRGB", "BitsPerComponent" => 8,
            },
            vec![255, 0, 0, 0, 255, 0, 0, 0, 255, 255, 255, 255],
        );
        let img_id = doc.add_object(img);
        let mut ops = String::from("BT /F1 10 Tf\n");
        let rows = [["Item", "Qty", "Price"], ["Pens", "40", "0.80"], ["Folders", "15", "1.20"]];
        for (r, row) in rows.iter().enumerate() {
            for (c, cell) in row.iter().enumerate() {
                ops.push_str(&format!("1 0 0 1 {} {} Tm ({}) Tj\n", 72 + c * 120, 700 - r as i32 * 14, cell));
            }
        }
        ops.push_str("ET q 20 0 0 20 300 300 cm /Im1 Do Q");
        let content_id = doc.add_object(Stream::new(dictionary! {}, ops.into_bytes()));
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page", "Parent" => pages_id, "Contents" => content_id,
            "MediaBox" => vec![0.into(), 0.into(), 612.into(), 792.into()],
            "Resources" => dictionary! {
                "Font" => dictionary! { "F1" => font_id },
                "XObject" => dictionary! { "Im1" => img_id },
            },
        });
        doc.objects.insert(pages_id, Object::Dictionary(dictionary! {
            "Type" => "Pages", "Kids" => vec![page_id.into()], "Count" => 1,
        }));
        let catalog_id = doc.add_object(dictionary! { "Type" => "Catalog", "Pages" => pages_id });
        doc.trailer.set("Root", catalog_id);
        let mut out = Vec::new();
        doc.save_to(&mut out).unwrap();
        out
    }

    #[test]
    fn reads_text_runs_with_positions() {
        let pdf = PdfDoc::from_bytes(&sample_pdf()).unwrap();
        assert_eq!(pdf.page_count(), 1);
        let t = pdf.page_text(0).unwrap();
        assert_eq!((t.width, t.height), (612.0, 792.0));
        assert_eq!(t.runs.len(), 9);
        let pens = t.runs.iter().find(|r| r.text == "Pens").unwrap();
        assert_eq!(pens.x, 72.0);
        assert_eq!(pens.y, 792.0 - 686.0);
        assert_eq!(pens.width, 4.0 * 5.0);
        assert_eq!(pens.size, 10.0);
        let price = t.runs.iter().find(|r| r.text == "0.80").unwrap();
        assert_eq!(price.x, 312.0);
    }

    #[test]
    fn extracts_rgb_image_as_png() {
        let pdf = PdfDoc::from_bytes(&sample_pdf()).unwrap();
        let imgs = pdf.page_images(0, 1).unwrap();
        assert_eq!(imgs.skipped, 0);
        assert_eq!(imgs.images.len(), 1);
        let img = &imgs.images[0];
        assert_eq!((img.width, img.height, img.format), (2, 2, ImageFormat::Png));
        let decoder = png::Decoder::new(std::io::Cursor::new(&img.data));
        let mut reader = decoder.read_info().unwrap();
        let mut buf = vec![0; reader.output_buffer_size().unwrap()];
        reader.next_frame(&mut buf).unwrap();
        assert_eq!(&buf[..6], &[255, 0, 0, 0, 255, 0]);
        // The size filter drops it.
        assert!(pdf.page_images(0, 3).unwrap().images.is_empty());
    }

    #[test]
    fn rejects_garbage() {
        assert!(matches!(PdfDoc::from_bytes(b"not a pdf"), Err(PdfError::Damaged { .. })));
    }

    #[test]
    fn tj_gaps_split_cells() {
        use lopdf::dictionary;
        let mut doc = Document::with_version("1.5");
        let pages_id = doc.new_object_id();
        let font_id = doc.add_object(dictionary! {
            "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica",
            "FirstChar" => 32, "Widths" => (32..127).map(|_| Object::Integer(500)).collect::<Vec<_>>(),
        });
        let ops = b"BT /F1 10 Tf 50 700 Td [(ab) -300 (cd) -4000 (ef)] TJ ET".to_vec();
        let content_id = doc.add_object(Stream::new(dictionary! {}, ops));
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page", "Parent" => pages_id, "Contents" => content_id,
            "MediaBox" => vec![0.into(), 0.into(), 600.into(), 800.into()],
            "Resources" => dictionary! { "Font" => dictionary! { "F1" => font_id } },
        });
        doc.objects.insert(pages_id, Object::Dictionary(dictionary! {
            "Type" => "Pages", "Kids" => vec![page_id.into()], "Count" => 1,
        }));
        let catalog_id = doc.add_object(dictionary! { "Type" => "Catalog", "Pages" => pages_id });
        doc.trailer.set("Root", catalog_id);
        let mut out = Vec::new();
        doc.save_to(&mut out).unwrap();
        let t = PdfDoc::from_bytes(&out).unwrap().page_text(0).unwrap();
        let texts: Vec<&str> = t.runs.iter().map(|r| r.text.as_str()).collect();
        assert_eq!(texts, ["ab cd", "ef"]);
        // ab (10) + 3 + cd (10) = 23, then 40 more.
        assert_eq!(t.runs[1].x, 50.0 + 23.0 + 40.0);
    }
}
