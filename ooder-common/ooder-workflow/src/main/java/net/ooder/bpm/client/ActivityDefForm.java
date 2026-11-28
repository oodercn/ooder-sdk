package net.ooder.bpm.client;


import java.util.List;

public interface ActivityDefForm extends java.io.Serializable {


    public List<ParticipantSelect> getEscomSelectedAtt();

    /**
     * @return
     */
    public List<ParticipantSelect> getUIActionSelectedAtt();

    /**s
     * @return
     */
    public List<ParticipantSelect> getTableSelectedAtt();


}
