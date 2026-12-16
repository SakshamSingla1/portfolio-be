package com.portfolio.servicesImpl;

import com.portfolio.ats.AtsReport;
import com.portfolio.ats.ResumeAtsAnalyzer;
import com.portfolio.ats.ResumeDocument;
import com.portfolio.ats.ResumeTextExtractor;
import com.portfolio.dao.file.FileAssetDao;
import com.portfolio.dao.resume.ResumeDao;
import com.portfolio.entities.FileAsset;
import com.portfolio.entities.Resume;
import com.portfolio.enums.ExceptionCodeEnum;
import com.portfolio.enums.ResourceTypeEnum;
import com.portfolio.enums.StatusEnum;
import com.portfolio.exceptions.GenericException;
import com.portfolio.services.ResumeAtsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeAtsServiceImpl implements ResumeAtsService {

    private static final long MAX_BYTES = 10L * 1024 * 1024;

    private final ResumeDao resumeDao;
    private final FileAssetDao fileAssetDao;
    private final RestTemplate restTemplate;

    @Override
    public AtsReport scoreSavedResume(Long profileId, Long resumeId, String jobDescription) throws GenericException {
        Resume resume = resumeDao.findById(resumeId)
                // someone else's resume answers exactly like a missing one
                .filter(r -> Objects.equals(r.getProfileId(), profileId) && r.getStatus() != StatusEnum.DELETED)
                .orElseThrow(() -> new GenericException(ExceptionCodeEnum.RESUME_NOT_FOUND, "Resume not found"));
        // The file's URL lives on its primary FileAsset (Cloudinary secure_url), like the list and the
        // public download use; Resume.fileUrl is a legacy column that uploads don't fill in.
        String url = fileAssetDao.findByResourceIdAndResourceTypeAndIsPrimaryTrue(resume.getId(), ResourceTypeEnum.RESUME)
                .map(FileAsset::getPath)
                .filter(p -> p != null && !p.isBlank())
                .orElse(resume.getFileUrl());
        return analyze(download(url), jobDescription);
    }

    @Override
    public AtsReport scoreUpload(MultipartFile file, String jobDescription) throws GenericException {
        if (file == null || file.isEmpty()) {
            throw new GenericException(ExceptionCodeEnum.BAD_REQUEST, "Choose a PDF to check");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new GenericException(ExceptionCodeEnum.BAD_REQUEST, "The PDF is larger than 10 MB");
        }
        try {
            return analyze(file.getBytes(), jobDescription);
        } catch (IOException e) {
            throw new GenericException(ExceptionCodeEnum.BAD_REQUEST, "Couldn't read the uploaded file");
        }
    }

    private AtsReport analyze(byte[] pdf, String jobDescription) throws GenericException {
        if (pdf == null || pdf.length < 5 || !new String(pdf, 0, 5).startsWith("%PDF")) {
            throw new GenericException(ExceptionCodeEnum.BAD_REQUEST, "Only PDF resumes can be scored");
        }
        try {
            ResumeDocument doc = ResumeTextExtractor.extract(pdf);
            return ResumeAtsAnalyzer.analyze(doc, jobDescription);
        } catch (ResumeTextExtractor.UnreadablePdfException e) {
            throw new GenericException(ExceptionCodeEnum.BAD_REQUEST, e.getMessage());
        }
    }

    /** Fetches a stored resume. Only https URLs (the app stores files on Cloudinary) are followed. */
    private byte[] download(String url) throws GenericException {
        if (url == null || !url.startsWith("https://")) {
            throw new GenericException(ExceptionCodeEnum.RESUME_NOT_FOUND, "Resume file not found");
        }
        try {
            byte[] bytes = restTemplate.getForObject(URI.create(url), byte[].class);
            if (bytes == null || bytes.length == 0) {
                throw new GenericException(ExceptionCodeEnum.RESUME_NOT_FOUND, "Resume file is empty");
            }
            if (bytes.length > MAX_BYTES) {
                throw new GenericException(ExceptionCodeEnum.BAD_REQUEST, "The resume file is larger than 10 MB");
            }
            return bytes;
        } catch (RestClientException | IllegalArgumentException e) {
            log.warn("Couldn't download resume file for ATS scoring: {}", e.getMessage());
            throw new GenericException(ExceptionCodeEnum.FILE_STREAM_FAILED, "Couldn't load the resume file. Please try again");
        }
    }
}
