package ca.sheridancollege.shtirthb.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import ca.sheridancollege.shtirthb.model.NewsletterCampaign;

public interface NewsletterCampaignRepository
        extends JpaRepository<NewsletterCampaign, Long> {

    // Administrator: drafts and sent newsletters that were not deleted,
    // newest first.
    @Query("""
            select c
              from NewsletterCampaign c
             where c.deletedAt is null
             order by c.createdAt desc, c.id desc
            """)
    List<NewsletterCampaign> findAllForAdmin();

    @Query("""
            select c
              from NewsletterCampaign c
             where c.id = :id
               and c.deletedAt is null
            """)
    Optional<NewsletterCampaign> findActiveById(@Param("id") Long id);

    // Customer dashboard: every published (sent) newsletter, newest first.
    @Query("""
            select c
              from NewsletterCampaign c
             where c.status <> 'DRAFT'
               and c.deletedAt is null
             order by c.sentAt desc, c.id desc
            """)
    List<NewsletterCampaign> findAllPublished();

    @Query("""
            select c
              from NewsletterCampaign c
             where c.id = :id
               and c.status <> 'DRAFT'
               and c.deletedAt is null
            """)
    Optional<NewsletterCampaign> findPublishedById(@Param("id") Long id);
}
