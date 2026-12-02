/*
 * @(#) EE_APIPX_WaitingCnx_Linux.java
 */

package esa.sle.impl.api.apipx.pxcs.local;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.lang.System.Logger.Level;
import java.lang.System.Logger;

import ccsds.sle.api.isle.exception.HRESULT;
import esa.sle.impl.api.apipx.pxcs.EE_APIPX_Link;

public class EE_APIPX_LocalWaitingCnx
{
    private static final Logger LOG = System.getLogger(EE_APIPX_LocalWaitingCnx.class.getName());

    private final String ipcAddress;

    private final boolean isDfl;

    private final List<EE_APIPX_Link> eeAPIPXLink;

    private EE_APIPX_LocalServerSocket serverSocket;

    private ConnAcceptingThread connAccTh;

    private final String instanceId;

    /** How long shutdown waits for the accepting thread, which ends at once when its socket closes. */
    private static final Duration ACCEPTING_THREAD_END = Duration.ofSeconds(5);

    public EE_APIPX_LocalWaitingCnx(String instanceKey, String ipcAddress, boolean isDfl)
    {
    	this.instanceId = instanceKey;
        this.ipcAddress = ipcAddress;
        this.isDfl = isDfl;
        this.eeAPIPXLink = new ArrayList<EE_APIPX_Link>();
        this.serverSocket = null;
    }

    public synchronized HRESULT start()
    {
        HRESULT res = HRESULT.E_FAIL;

        if (this.serverSocket != null)
        {
            return HRESULT.E_FAIL;
        }

        // create and bind the socket
        res = servListen();

        if (res == HRESULT.S_OK)
        {
            // create and start the Connection Acceptance Thread
            this.connAccTh = new ConnAcceptingThread();
            this.connAccTh.start();
        }
        else
        {
            return HRESULT.E_FAIL;
        }

        return HRESULT.S_OK;
    }

    public void shutdown()
    {
        terminateThread();
        // Unlike a TCP server socket, closing a local one closes every socket it accepted. Disconnect
        // the links first, as the accepting thread does for TCP, so that their receiving threads see a
        // requested disconnection rather than reporting a broken link.
        cleanLink(true);

        try
        {
            this.serverSocket.close();
        }
        catch (IOException e)
        {
            // No reason to log
        }

        // The accepting thread ends now and disconnects what it accepted meanwhile. Wait for it, so
        // that nothing of the communication server runs after its shutdown returned.
        if (this.connAccTh != null && this.connAccTh != Thread.currentThread())
        {
            try
            {
                this.connAccTh.join(ACCEPTING_THREAD_END.toMillis());
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }
    }

    private HRESULT servListen()
    {
        try
        {
            LOG.log(Level.INFO, "Creating and binding the server socket to " + this.ipcAddress);
            this.serverSocket = new EE_APIPX_LocalServerSocket(this.ipcAddress);
        }
        catch (IOException e)
        {
            LOG.log(Level.ERROR, "Cannot create and bind the server socket: " + e.getMessage(), e);
            return HRESULT.E_FAIL;
        }

        return HRESULT.S_OK;
    }

    public HRESULT waitMsg()
    {
        cleanLink(false);
        EE_APIPX_LocalSocket socket = null;
        try
        {
            socket = this.serverSocket.accept();
        }
        catch (IOException e)
        {
            if (this.connAccTh.isRunning)
            {
                LOG.log(Level.ERROR, "Cannot accept connection: " + e.getMessage(), e);
            }
            return HRESULT.E_FAIL;
        }

        // a socket is connected, create a link
        EE_APIPX_Link pLink = new EE_APIPX_LocalLink(this.instanceId, socket, this.isDfl);
        synchronized (this)
        {
            // add the link to the list and create the waiting thread message: shutdown disconnects
            // the links of the list from another thread, and a link without its thread cannot be
            // disconnected
            this.eeAPIPXLink.add(pLink);
            pLink.waitMsg();
        }

        return HRESULT.S_OK;
    }

    public synchronized void cleanLink(boolean forceClose)
    {
        for (Iterator<EE_APIPX_Link> it = this.eeAPIPXLink.iterator(); it.hasNext();)
        {
            EE_APIPX_Link link = it.next();
            if (forceClose)
            {
                // force the link to be closed and deleted
                link.disconnect();
                it.remove();
            }
            else if (link.isClosed())
            {
                it.remove();
            }
        }
    }

    private void terminateThread()
    {
        this.connAccTh.stopRunning();
    }


    private class ConnAcceptingThread extends Thread
    {
        private volatile boolean isRunning;


        public ConnAcceptingThread()
        {
            this.isRunning = true;
        }

        @Override
        public void run()
        {
            HRESULT res = HRESULT.S_OK;

            // waits for incoming connections
            while (this.isRunning && res == HRESULT.S_OK)
            {
                res = waitMsg();
            }

            cleanLink(true);
        }

        public void stopRunning()
        {
            this.isRunning = false;
        }
    }
}
